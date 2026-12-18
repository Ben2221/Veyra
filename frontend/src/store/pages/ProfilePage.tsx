import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState, type FormEvent } from 'react';
import { ApiError } from '../../lib/api/client';
import { account as accountApi } from '../../lib/api/endpoints';
import type { Account } from '../../lib/api/types';
import { useAuth } from '../../lib/auth';
import { formatDate, humanize } from '../../lib/format';
import { useDocumentTitle } from '../../lib/use-document-title';
import { useToast } from '../../components/toast';
import { Badge, Button, Card, CardHeader, ErrorState, Field, FormError, Input, LoadingBlock } from '../../components/ui';
import { AccountTabs } from '../AccountTabs';

export function ProfilePage() {
  useDocumentTitle('Profile');
  const profile = useQuery({ queryKey: ['account'], queryFn: accountApi.get });
  return (
    <div className="mx-auto max-w-4xl px-4 py-10 sm:px-6">
      <h1 className="text-3xl font-semibold tracking-tight text-ink">Your account</h1>
      <AccountTabs />
      <div className="mt-6 space-y-6">
        {profile.isPending ? (
          <Card><LoadingBlock label="Loading your profile" /></Card>
        ) : profile.isError ? (
          <Card><ErrorState error={profile.error} onRetry={() => profile.refetch()} /></Card>
        ) : (
          <>
            <DetailsForm account={profile.data} />
            <PasswordForm />
          </>
        )}
      </div>
    </div>
  );
}

function DetailsForm({ account }: { account: Account }) {
  const queryClient = useQueryClient();
  const { reloadAccount } = useAuth();
  const toast = useToast();
  const [fullName, setFullName] = useState(account.fullName);
  const save = useMutation({
    mutationFn: () => accountApi.update(fullName.trim()),
    onSuccess: (updated) => {
      queryClient.setQueryData(['account'], updated);
      void reloadAccount();
      toast.success('Your name was saved.');
    },
  });
  const submit = (event: FormEvent) => {
    event.preventDefault();
    save.mutate();
  };
  const problem = save.error instanceof ApiError ? save.error : null;

  return (
    <Card>
      <CardHeader title="Details" description={`Member since ${formatDate(account.createdAt)}`} />
      <form onSubmit={submit} className="space-y-4 px-5 py-5">
        {problem && problem.fieldErrors.length === 0 && <FormError error={problem} />}
        <div className="grid gap-4 sm:grid-cols-2">
          <Field label="Full name" error={problem?.fieldError('fullName')}>
            {(props) => <Input {...props} autoComplete="name" maxLength={100} value={fullName} onChange={(e) => setFullName(e.target.value)} />}
          </Field>
          <Field label="Email" hint="Your email cannot be changed.">
            {(props) => <Input {...props} value={account.email} readOnly disabled />}
          </Field>
        </div>
        <div className="flex items-center justify-between gap-4">
          <div className="flex gap-1.5">
            {account.roles.map((role) => (
              <Badge key={role}>{humanize(role)}</Badge>
            ))}
          </div>
          <Button type="submit" variant="primary" loading={save.isPending} disabled={!fullName.trim() || fullName.trim() === account.fullName}>
            Save
          </Button>
        </div>
      </form>
    </Card>
  );
}

function PasswordForm() {
  const toast = useToast();
  const [current, setCurrent] = useState('');
  const [next, setNext] = useState('');
  const change = useMutation({
    mutationFn: () => accountApi.changePassword(current, next),
    onSuccess: () => {
      setCurrent('');
      setNext('');
      toast.success('Your password was changed.');
    },
  });
  const submit = (event: FormEvent) => {
    event.preventDefault();
    change.mutate();
  };
  const problem = change.error instanceof ApiError ? change.error : null;
  const tooShort = next.length > 0 && next.length < 12;

  return (
    <Card>
      <CardHeader title="Password" description="Use at least 12 characters." />
      <form onSubmit={submit} className="space-y-4 px-5 py-5">
        {problem && problem.fieldErrors.length === 0 && <FormError error={problem} />}
        <div className="grid gap-4 sm:grid-cols-2">
          <Field label="Current password" error={problem?.fieldError('currentPassword')}>
            {(props) => (
              <Input {...props} type="password" autoComplete="current-password" value={current} onChange={(e) => setCurrent(e.target.value)} />
            )}
          </Field>
          <Field label="New password" error={problem?.fieldError('newPassword') ?? (tooShort ? 'Use at least 12 characters.' : undefined)}>
            {(props) => (
              <Input {...props} type="password" autoComplete="new-password" maxLength={128} value={next} onChange={(e) => setNext(e.target.value)} />
            )}
          </Field>
        </div>
        <div className="flex justify-end">
          <Button type="submit" loading={change.isPending} disabled={!current || next.length < 12}>
            Change password
          </Button>
        </div>
      </form>
    </Card>
  );
}
