import { createContext, useContext, useEffect, useState, type ReactNode } from "react";
import { loadAccountProfile, signOutOfAccount } from "../api/accountProfile";
type AuthContextType = { authenticated: boolean; email: string | null; logout: () => Promise<void>; loading: boolean };
const AuthContext = createContext<AuthContextType | null>(null);
export function AuthProvider({ children }: { children: ReactNode }) {
  const [authenticated, setAuthenticated] = useState(false);
  const [loading, setLoading] = useState(true);
  const [email, setEmail] = useState<string | null>(null);
  useEffect(() => {
    let active = true;
    void loadAccountProfile().then((identity) => {
      if (active) {
        setAuthenticated(true);
        setEmail(identity.email);
      }
    }, () => { if (active) setAuthenticated(false); })
      .finally(() => { if (active) setLoading(false); });
    return () => { active = false; };
  }, []);
  return <AuthContext.Provider value={{ authenticated, email, logout: signOutOfAccount, loading }}>{children}</AuthContext.Provider>;
}
// This module intentionally keeps its context hook with its provider.
// eslint-disable-next-line react-refresh/only-export-components
export function useAuth() {
  const ctx = useContext(AuthContext);
  if (!ctx) throw new Error("useAuth must be used inside AuthProvider");
  return ctx;
}
