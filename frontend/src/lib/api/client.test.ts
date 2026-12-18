import { afterEach, describe, expect, it } from 'vitest';
import { fakeToken, mockApi, resetSession } from '../../test/api';
import { ApiError, call, currentToken, http, refreshSession, setToken } from './client';

afterEach(resetSession);

describe('refreshing the session', () => {
  it('sends one refresh for any number of simultaneous callers', async () => {
    // The server rotates the refresh cookie and treats a reused one as stolen, so a second
    // concurrent refresh would sign the person out.
    const api = mockApi({
      'POST /auth/refresh': () => [200, { accessToken: fakeToken(), tokenType: 'Bearer', expiresIn: 600 }],
    });
    const tokens = await Promise.all([refreshSession(), refreshSession(), refreshSession()]);
    expect(api.find('POST', '/auth/refresh')).toHaveLength(1);
    expect(new Set(tokens).size).toBe(1);
    expect(currentToken()).toBe(tokens[0]);
  });

  it('forgets the token when the session has ended', async () => {
    setToken({ accessToken: fakeToken(), tokenType: 'Bearer', expiresIn: 600 });
    mockApi({ 'POST /auth/refresh': () => [401, { code: 'INVALID_REFRESH_TOKEN' }] });
    await expect(refreshSession()).resolves.toBeNull();
    expect(currentToken()).toBeNull();
  });

  it('refreshes once and repeats a request that was refused for an expired token', async () => {
    setToken({ accessToken: 'expired', tokenType: 'Bearer', expiresIn: 600 });
    const fresh = fakeToken();
    const api = mockApi({
      'POST /auth/refresh': () => [200, { accessToken: fresh, tokenType: 'Bearer', expiresIn: 600 }],
      'GET /cart': ({ config }) =>
        config.headers.get('Authorization') === `Bearer ${fresh}` ? [200, { items: [] }] : [401, { code: 'UNAUTHENTICATED' }],
    });
    await expect(call(http.get('/cart'))).resolves.toEqual({ items: [] });
    expect(api.find('GET', '/cart')).toHaveLength(2);
    expect(api.find('POST', '/auth/refresh')).toHaveLength(1);
  });
});

describe('errors', () => {
  it('turns a problem response into an ApiError with its code, fields and reference', async () => {
    mockApi({
      'POST /auth/register': () => [
        400,
        {
          status: 400,
          code: 'VALIDATION_FAILED',
          detail: 'Some fields are invalid.',
          correlationId: 'abc-123',
          errors: [{ field: 'password', message: 'size must be between 12 and 128' }],
        },
      ],
    });
    const error = await call(http.post('/auth/register', {})).catch((caught: unknown) => caught);
    expect(error).toBeInstanceOf(ApiError);
    const problem = error as ApiError;
    expect(problem.code).toBe('VALIDATION_FAILED');
    expect(problem.correlationId).toBe('abc-123');
    expect(problem.fieldError('password')).toBe('size must be between 12 and 128');
  });

  it('reads Retry-After when rate limited', async () => {
    mockApi({ 'GET /products': () => [429, { code: 'RATE_LIMITED', detail: 'Slow down.' }, { 'retry-after': '6' }] });
    const error = (await call(http.get('/products')).catch((caught: unknown) => caught)) as ApiError;
    expect(error.status).toBe(429);
    expect(error.retryAfterSeconds).toBe(6);
  });
});
