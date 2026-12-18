import { ButtonLink } from '../components/ui';
import { useDocumentTitle } from '../lib/use-document-title';

export function NotFoundPage() {
  useDocumentTitle('Not found');
  return (
    <div className="mx-auto max-w-md px-6 py-24 text-center">
      <p className="font-mono text-sm text-ink-faint">404</p>
      <h1 className="mt-2 text-xl font-semibold text-ink">This page does not exist</h1>
      <p className="mt-2 text-sm text-ink-muted">Check the address, or start again from the shop.</p>
      <ButtonLink to="/" variant="primary" className="mt-6">
        Go to the shop
      </ButtonLink>
    </div>
  );
}
