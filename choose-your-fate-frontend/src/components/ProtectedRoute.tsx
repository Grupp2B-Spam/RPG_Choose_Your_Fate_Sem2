import { Navigate } from "react-router-dom";
import { useAuth } from "../context/AuthContext";
import type { JSX } from "react";

export default function ProtectedRoute({ children }: { children: JSX.Element }) {
  const { authenticated, loading } = useAuth();

  if (loading) return null;

  if (!authenticated) {
    return <Navigate to="/" />;
  }

  return children;
}
