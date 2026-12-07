import { Navigate } from "react-router-dom";

// Old bookmarks go directly to the character page; identity comes from Keycloak.
export default function PlayerProfile() {
  return <Navigate to="/account" replace />;
}
