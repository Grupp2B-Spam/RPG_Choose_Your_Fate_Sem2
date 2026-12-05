import { useEffect } from "react";
import { Navigate } from "react-router-dom";
import { accountLoginPath } from "../../api/accountProfile";
import { useAuth } from "../../context/AuthContext";

export default function Login() {
  const { authenticated, loading } = useAuth();

  useEffect(() => {
    if (!loading && !authenticated) {
      window.location.replace(accountLoginPath);
    }
  }, [authenticated, loading]);

  if (loading || !authenticated) return <p>Redirecting to sign in...</p>;
  return <Navigate to="/account" replace />;
}
