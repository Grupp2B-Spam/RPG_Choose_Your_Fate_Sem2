import { createContext, useContext, useEffect, useState, type ReactNode } from "react";
import { loadAccountProfile, signOutOfAccount } from "../api/accountProfile";
type AuthContextType = { authenticated: boolean; token: null; logout: () => Promise<void>; loading: boolean };
const AuthContext = createContext<AuthContextType | null>(null);
export function AuthProvider({ children }: { children: ReactNode }) {
  const [authenticated, setAuthenticated] = useState(false);
  const [loading, setLoading] = useState(true);
  useEffect(() => {
    let active = true;
    void loadAccountProfile().then(() => { if (active) setAuthenticated(true); }, () => { if (active) setAuthenticated(false); })
      .finally(() => { if (active) setLoading(false); });
    return () => { active = false; };
  }, []);
  return <AuthContext.Provider value={{ authenticated, token: null, logout: signOutOfAccount, loading }}>{children}</AuthContext.Provider>;
}
export function useAuth() {
  const ctx = useContext(AuthContext);
  if (!ctx) throw new Error("useAuth must be used inside AuthProvider");
  return ctx;
}
