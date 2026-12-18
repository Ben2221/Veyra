import { useQueryClient } from '@tanstack/react-query';
import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react';
import { onTokenChange, readClaims, refreshSession, setToken } from './api/client';
import { account as accountApi, auth } from './api/endpoints';
import type { Account, Role } from './api/types';

type SessionState =
  | { status: 'loading' }
  | { status: 'anonymous' }
  | { status: 'signed-in'; userId: string; roles: Role[]; account: Account | null };

interface AuthContextValue {
  session: SessionState;
  signIn: (email: string, password: string) => Promise<void>;
  signOut: () => Promise<void>;
  /** Called after the profile changes, so the header shows the new name. */
  reloadAccount: () => Promise<void>;
  hasRole: (...roles: Role[]) => boolean;
}

const AuthContext = createContext<AuthContextValue | null>(null);

function stateFor(token: string | null, account: Account | null): SessionState {
  const claims = token ? readClaims(token) : null;
  if (!claims) return { status: 'anonymous' };
  return { status: 'signed-in', userId: claims.sub, roles: claims.roles as Role[], account };
}

export function AuthProvider({ children }: { children: ReactNode }) {
  const queryClient = useQueryClient();
  const [session, setSession] = useState<SessionState>({ status: 'loading' });

  const loadAccount = useCallback(async () => {
    try {
      const account = await accountApi.get();
      setSession((current) => (current.status === 'signed-in' ? { ...current, account } : current));
    } catch {
      // The header then shows the email-less fallback; pages that need the account load it themselves.
    }
  }, []);

  useEffect(() => {
    const unsubscribe = onTokenChange((token) => {
      setSession((current) => stateFor(token, current.status === 'signed-in' ? current.account : null));
    });
    // A reload loses the access token; the refresh cookie brings the session back.
    refreshSession()
      .catch(() => null)
      .then((token) => {
        setSession(stateFor(token, null));
        if (token) void loadAccount();
      });
    return unsubscribe;
  }, [loadAccount]);

  const signIn = useCallback(
    async (email: string, password: string) => {
      const token = await auth.login(email, password);
      queryClient.clear();
      setToken(token);
      await loadAccount();
    },
    [loadAccount, queryClient],
  );

  const signOut = useCallback(async () => {
    try {
      await auth.logout();
    } finally {
      setToken(null);
      queryClient.clear();
    }
  }, [queryClient]);

  const value = useMemo<AuthContextValue>(
    () => ({
      session,
      signIn,
      signOut,
      reloadAccount: loadAccount,
      hasRole: (...roles) => session.status === 'signed-in' && roles.some((role) => session.roles.includes(role)),
    }),
    [session, signIn, signOut, loadAccount],
  );

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): AuthContextValue {
  const value = useContext(AuthContext);
  if (!value) throw new Error('useAuth must be used inside AuthProvider');
  return value;
}
