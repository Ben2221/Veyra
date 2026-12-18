import { useState, type FormEvent, type ReactNode } from 'react';
import { Link, Navigate, useNavigate, useSearchParams } from 'react-router';
import { ApiError } from '../../lib/api/client';
import { auth } from '../../lib/api/endpoints';
import { useAuth } from '../../lib/auth';
import { useDocumentTitle } from '../../lib/use-document-title';
import { Button, Field, FormError, Input } from '../../components/ui';

/** Only paths on this site, so that a crafted link cannot send someone elsewhere after signing in. */
function safeNext(next: string | null): string {
  return next && next.startsWith('/') && !next.startsWith('//') ? next : '/';
}

function AuthCard({ title, description, children, footer }: { title: string; description: string; children: ReactNode; footer: ReactNode }) {
  return (
    <div className="mx-auto flex max-w-sm flex-col px-4 py-16 sm:py-24">
      <h1 className="text-2xl font-semibold tracking-tight text-ink">{title}</h1>
      <p className="mt-1.5 text-sm text-ink-muted">{description}</p>
      <div className="mt-8">{children}</div>
      <p className="mt-8 text-sm text-ink-muted">{footer}</p>
    </div>
  );
}

export function SignInPage() {
  useDocumentTitle('Sign in');
  const { session, signIn } = useAuth();
  const navigate = useNavigate();
  const [params] = useSearchParams();
  const next = safeNext(params.get('next'));
  const [email, setEmail] = useState(params.get('email') ?? '');
  const [password, setPassword] = useState('');
  const [error, setError] = useState<unknown>(null);
  const [pending, setPending] = useState(false);

  if (session.status === 'signed-in' && !pending) return <Navigate to={next} replace />;

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    setPending(true);
    setError(null);
    try {
      await signIn(email.trim(), password);
      navigate(next, { replace: true });
    } catch (caught) {
      setError(caught);
      setPending(false);
    }
  };

  return (
    <AuthCard
      title="Sign in"
      description="Welcome back. Sign in to see your cart and orders."
      footer={
        <>
          New to Veyra?{' '}
          <Link to={`/register?next=${encodeURIComponent(next)}`} className="font-medium text-accent hover:underline">
            Create an account
          </Link>
        </>
      }
    >
      <form onSubmit={submit} className="space-y-4" noValidate>
        {error ? <FormError error={error} /> : null}
        <Field label="Email">
          {(props) => (
            <Input {...props} type="email" autoComplete="email" required value={email} onChange={(e) => setEmail(e.target.value)} />
          )}
        </Field>
        <Field label="Password">
          {(props) => (
            <Input
              {...props}
              type="password"
              autoComplete="current-password"
              required
              value={password}
              onChange={(e) => setPassword(e.target.value)}
            />
          )}
        </Field>
        <Button type="submit" variant="primary" size="lg" className="w-full" loading={pending} disabled={!email || !password}>
          Sign in
        </Button>
      </form>
    </AuthCard>
  );
}

export function RegisterPage() {
  useDocumentTitle('Create an account');
  const { session, signIn } = useAuth();
  const navigate = useNavigate();
  const [params] = useSearchParams();
  const next = safeNext(params.get('next'));
  const [form, setForm] = useState({ fullName: '', email: '', password: '' });
  const [error, setError] = useState<unknown>(null);
  const [pending, setPending] = useState(false);

  if (session.status === 'signed-in' && !pending) return <Navigate to={next} replace />;

  const problem = error instanceof ApiError ? error : null;
  const passwordTooShort = form.password.length > 0 && form.password.length < 12;

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    setPending(true);
    setError(null);
    try {
      await auth.register({ fullName: form.fullName.trim(), email: form.email.trim(), password: form.password });
      await signIn(form.email.trim(), form.password);
      navigate(next, { replace: true });
    } catch (caught) {
      setError(caught);
      setPending(false);
    }
  };

  const set = (key: keyof typeof form) => (event: React.ChangeEvent<HTMLInputElement>) =>
    setForm((current) => ({ ...current, [key]: event.target.value }));

  return (
    <AuthCard
      title="Create an account"
      description="An account keeps your cart and lets you follow your orders."
      footer={
        <>
          Already have an account?{' '}
          <Link to={`/sign-in?next=${encodeURIComponent(next)}`} className="font-medium text-accent hover:underline">
            Sign in
          </Link>
        </>
      }
    >
      <form onSubmit={submit} className="space-y-4" noValidate>
        {problem && problem.fieldErrors.length === 0 ? <FormError error={error} /> : null}
        <Field label="Full name" error={problem?.fieldError('fullName')}>
          {(props) => <Input {...props} autoComplete="name" required maxLength={100} value={form.fullName} onChange={set('fullName')} />}
        </Field>
        <Field label="Email" error={problem?.fieldError('email')}>
          {(props) => <Input {...props} type="email" autoComplete="email" required value={form.email} onChange={set('email')} />}
        </Field>
        <Field
          label="Password"
          hint="At least 12 characters. A short sentence is easy to remember."
          error={problem?.fieldError('password') ?? (passwordTooShort ? 'Use at least 12 characters.' : undefined)}
        >
          {(props) => (
            <Input {...props} type="password" autoComplete="new-password" required maxLength={128} value={form.password} onChange={set('password')} />
          )}
        </Field>
        <Button
          type="submit"
          variant="primary"
          size="lg"
          className="w-full"
          loading={pending}
          disabled={!form.fullName.trim() || !form.email.trim() || form.password.length < 12}
        >
          Create account
        </Button>
      </form>
    </AuthCard>
  );
}
