import axios, { AxiosError, type AxiosRequestConfig, type InternalAxiosRequestConfig } from 'axios';
import type { FieldError, TokenResponse } from './types';

declare module 'axios' {
  interface AxiosRequestConfig {
    /** Sends no access token and never triggers a refresh: for the sign-in calls themselves. */
    skipAuth?: boolean;
    /** Set on the one repeat that follows a refresh, so that a second 401 is final. */
    retried?: boolean;
  }
}

/**
 * Every call goes to the same origin: Vite's proxy in development, Nginx in a container. The
 * refresh cookie is therefore first-party, and no CORS preflight is needed.
 */
export const http = axios.create({
  baseURL: '/api/v1',
  timeout: 15_000,
  headers: { Accept: 'application/json' },
});

// The access token lives only in memory. A script on the page could read localStorage, and the
// refresh cookie, which survives a reload, is HttpOnly. See docs/adr/0008-token-strategy.md.
let accessToken: string | null = null;
let expiresAt = 0;
const listeners = new Set<(token: string | null) => void>();

export function currentToken(): string | null {
  return accessToken;
}

export function setToken(token: TokenResponse | null): void {
  accessToken = token?.accessToken ?? null;
  expiresAt = token ? Date.now() + token.expiresIn * 1000 : 0;
  listeners.forEach((listener) => listener(accessToken));
}

export function onTokenChange(listener: (token: string | null) => void): () => void {
  listeners.add(listener);
  return () => listeners.delete(listener);
}

let refreshing: Promise<string | null> | null = null;

/**
 * Exchanges the refresh cookie for a new access token. The server rotates the cookie on every use
 * and treats a reused one as stolen, so concurrent callers must share one request.
 */
export function refreshSession(): Promise<string | null> {
  refreshing ??= http
    .post<TokenResponse>('/auth/refresh', null, { skipAuth: true })
    .then((response) => {
      setToken(response.data);
      return response.data.accessToken;
    })
    .catch((error: unknown) => {
      if (error instanceof AxiosError && error.response && error.response.status < 500) {
        setToken(null);
        return null;
      }
      throw error;
    })
    .finally(() => {
      refreshing = null;
    });
  return refreshing;
}

http.interceptors.request.use(async (config: InternalAxiosRequestConfig) => {
  if (config.skipAuth) {
    return config;
  }
  // Refreshes a little early rather than sending a token that expires on the way.
  if (accessToken && Date.now() > expiresAt - 30_000) {
    await refreshSession().catch(() => null);
  }
  if (accessToken) {
    config.headers.set('Authorization', `Bearer ${accessToken}`);
  }
  return config;
});

http.interceptors.response.use(undefined, async (error: unknown) => {
  if (!(error instanceof AxiosError) || !error.config) {
    throw error;
  }
  const config = error.config as AxiosRequestConfig;
  if (error.response?.status === 401 && !config.skipAuth && !config.retried && accessToken) {
    const token = await refreshSession().catch(() => null);
    if (token) {
      return http.request({ ...config, retried: true });
    }
  }
  throw error;
});

/** An RFC 9457 problem, or a stand-in for a network failure. Act on `code`; show `detail`. */
export class ApiError extends Error {
  readonly status: number;
  readonly code: string;
  readonly detail: string;
  readonly correlationId: string | null;
  readonly fieldErrors: FieldError[];
  readonly retryAfterSeconds: number | null;

  constructor(init: {
    status: number;
    code: string;
    detail: string;
    correlationId?: string | null;
    fieldErrors?: FieldError[];
    retryAfterSeconds?: number | null;
  }) {
    super(init.detail);
    this.name = 'ApiError';
    this.status = init.status;
    this.code = init.code;
    this.detail = init.detail;
    this.correlationId = init.correlationId ?? null;
    this.fieldErrors = init.fieldErrors ?? [];
    this.retryAfterSeconds = init.retryAfterSeconds ?? null;
  }

  /** The message for one form field, if the server rejected it. */
  fieldError(field: string): string | undefined {
    return this.fieldErrors.find((error) => error.field === field)?.message;
  }
}

interface ProblemBody {
  status?: number;
  code?: string;
  detail?: string;
  title?: string;
  correlationId?: string;
  errors?: FieldError[];
}

export function toApiError(error: unknown): ApiError {
  if (error instanceof ApiError) {
    return error;
  }
  if (error instanceof AxiosError) {
    const response = error.response;
    if (!response) {
      return new ApiError({
        status: 0,
        code: 'NETWORK',
        detail: 'Veyra cannot be reached. Check your connection and try again.',
      });
    }
    const body = (typeof response.data === 'object' && response.data !== null ? response.data : {}) as ProblemBody;
    const retryAfter = Number(response.headers['retry-after']);
    return new ApiError({
      status: response.status,
      code: body.code ?? `HTTP_${response.status}`,
      detail: body.detail ?? body.title ?? defaultDetail(response.status),
      correlationId: body.correlationId ?? (response.headers['x-correlation-id'] as string | undefined) ?? null,
      fieldErrors: Array.isArray(body.errors) ? body.errors : [],
      retryAfterSeconds: Number.isFinite(retryAfter) ? retryAfter : null,
    });
  }
  return new ApiError({ status: 0, code: 'UNKNOWN', detail: 'Something went wrong. Try again.' });
}

function defaultDetail(status: number): string {
  if (status === 401) return 'Sign in to continue.';
  if (status === 403) return 'Your role does not allow this action.';
  if (status === 404) return 'This could not be found.';
  if (status === 429) return 'Too many requests. Wait a moment and try again.';
  if (status >= 500) return 'Veyra is having trouble right now. Try again shortly.';
  return 'The request could not be completed.';
}

/** Runs a request and turns any failure into an ApiError, so callers handle one type. */
export async function call<T>(request: Promise<{ data: T }>): Promise<T> {
  try {
    return (await request).data;
  } catch (error) {
    throw toApiError(error);
  }
}

/** A new key for an operation that must not happen twice, such as placing an order. */
export function idempotencyKey(): string {
  return crypto.randomUUID();
}

/** Reads the claims of an access token for display. The server verifies the token; this does not. */
export function readClaims(token: string): { sub: string; roles: string[]; exp: number } | null {
  try {
    const payload = token.split('.')[1];
    if (!payload) return null;
    const json = atob(payload.replace(/-/g, '+').replace(/_/g, '/'));
    const claims = JSON.parse(json) as { sub?: string; roles?: string[]; exp?: number };
    return { sub: claims.sub ?? '', roles: claims.roles ?? [], exp: claims.exp ?? 0 };
  } catch {
    return null;
  }
}
