import { useEffect } from "react";
import { Navigate, useSearchParams } from "react-router-dom";
import { accountLoginPath } from "../../api/accountProfile";
import { useAuth } from "../../context/AuthContext";

export default function Login() {
  const { authenticated, loading } = useAuth();
  const [params] = useSearchParams();
  const failed = params.get("login") === "failed";

  useEffect(() => {
    if (!loading && !authenticated && !failed) {
      window.location.replace(accountLoginPath);
    }
  }, [authenticated, loading, failed]);

  if (!loading && !authenticated && failed) return <div>
    <p role="alert">Keycloak sign-in could not be completed.</p>
    <a href={accountLoginPath}>Try signing in again</a>
  </div>;
  if (loading || !authenticated) return <p>Redirecting to sign in...</p>;
  return <Navigate to="/account" replace />;
}
