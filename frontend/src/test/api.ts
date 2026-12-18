import { AxiosError, AxiosHeaders, type AxiosAdapter, type InternalAxiosRequestConfig } from 'axios';
import { http, setToken } from '../lib/api/client';
import type { Role } from '../lib/api/types';

type Reply = [status: number, body?: unknown, headers?: Record<string, string>];
type Handler = (request: { config: InternalAxiosRequestConfig; params: Record<string, string>; body: unknown; query: URLSearchParams }) => Reply;

export interface Call {
  method: string;
  path: string;
  body: unknown;
  headers: Record<string, unknown>;
  query: URLSearchParams;
}

/**
 * Answers the API client's requests in memory, by "METHOD /path" with :params. Tests use the real
 * client, interceptors and error mapping; only the network is replaced.
 */
export function mockApi(handlers: Record<string, Handler>) {
  const calls: Call[] = [];
  const routes = Object.entries(handlers).map(([key, handler]) => {
    const [method, pattern] = key.split(' ') as [string, string];
    const names: string[] = [];
    const regex = new RegExp(`^${pattern.replace(/:([a-zA-Z]+)/g, (_, name: string) => {
      names.push(name);
      return '([^/]+)';
    })}$`);
    return { method, regex, names, handler };
  });

  const adapter: AxiosAdapter = async (config) => {
    const url = new URL(config.url ?? '', 'http://veyra.test/');
    const path = url.pathname.replace(/^\/api\/v1/, '');
    const query = new URLSearchParams(url.search);
    for (const [key, value] of Object.entries((config.params ?? {}) as Record<string, unknown>)) {
      if (value !== undefined && value !== null) query.set(key, String(value));
    }
    const method = (config.method ?? 'get').toUpperCase();
    const body = typeof config.data === 'string' ? JSON.parse(config.data) : config.data;
    calls.push({ method, path, body, headers: AxiosHeaders.from(config.headers).toJSON(), query });
    const route = routes.find((candidate) => candidate.method === method && candidate.regex.test(path));
    const [status, data, headers] = route
      ? route.handler({
          config,
          body,
          query,
          params: Object.fromEntries(route.names.map((name, index) => [name, path.match(route.regex)?.[index + 1] ?? ''])),
        })
      : ([404, { code: 'NOT_FOUND', detail: `No handler for ${method} ${path}` }] as Reply);
    const response = { data, status, statusText: String(status), headers: headers ?? {}, config, request: {} };
    if (status >= 400) {
      throw new AxiosError(`Request failed with status code ${status}`, 'ERR_BAD_RESPONSE', config, {}, response);
    }
    return response;
  };

  http.defaults.adapter = adapter;
  return {
    calls,
    find: (method: string, path: string) => calls.filter((call) => call.method === method && call.path === path),
  };
}

/** An access token with the given roles. Unsigned: only the server verifies signatures. */
export function fakeToken(roles: Role[] = ['CUSTOMER'], userId = '0197a1c0-0000-7000-8000-0000000000aa'): string {
  const encode = (value: object) => btoa(JSON.stringify(value)).replace(/=+$/, '').replace(/\+/g, '-').replace(/\//g, '_');
  return `${encode({ alg: 'ES256' })}.${encode({ sub: userId, roles, exp: Math.floor(Date.now() / 1000) + 600 })}.signature`;
}

/** Handlers for a signed-in session: the refresh call that restores it, and the account. */
export function session(roles: Role[] = ['CUSTOMER']): Record<string, Handler> {
  return {
    'POST /auth/refresh': () => [200, { accessToken: fakeToken(roles), tokenType: 'Bearer', expiresIn: 600 }],
    'GET /account': () => [
      200,
      { id: '0197a1c0-0000-7000-8000-0000000000aa', email: 'ada@example.com', fullName: 'Ada Lovelace', roles, createdAt: '2026-01-05T10:00:00Z' },
    ],
  };
}

export function anonymous(): Record<string, Handler> {
  return { 'POST /auth/refresh': () => [401, { code: 'INVALID_REFRESH_TOKEN', detail: 'The session has ended.' }] };
}

export function resetSession() {
  setToken(null);
}

export const usd = (amountMinor: number) => ({ amountMinor, currency: 'USD' });
