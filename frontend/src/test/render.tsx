import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render } from '@testing-library/react';
import type { ReactElement } from 'react';
import { createMemoryRouter, RouterProvider, type RouteObject } from 'react-router';
import { AuthProvider } from '../lib/auth';
import { ToastProvider } from '../components/toast';

/**
 * Renders a page inside the same providers as the app, at a URL. Extra routes stand in for the
 * pages a test navigates to, so the test can see where it ended up.
 */
export function renderPage(element: ReactElement, { path = '/', url = path, routes = [] }: { path?: string; url?: string; routes?: RouteObject[] } = {}) {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false, gcTime: Infinity }, mutations: { retry: false } },
  });
  const router = createMemoryRouter(
    [
      { path, element },
      ...routes,
      { path: '*', element: <p>Other page</p> },
    ],
    { initialEntries: [url] },
  );
  const result = render(
    <QueryClientProvider client={queryClient}>
      <AuthProvider>
        <ToastProvider>
          <RouterProvider router={router} />
        </ToastProvider>
      </AuthProvider>
    </QueryClientProvider>,
  );
  return { ...result, router, queryClient };
}

export function at(path: string, text: string): RouteObject {
  return { path, element: <p>{text}</p> };
}
