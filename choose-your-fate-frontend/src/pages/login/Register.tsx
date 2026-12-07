import { Navigate } from "react-router-dom";

// Registration is offered on Keycloak's hosted sign-in page, not by the game API.
export default function Register() {
  return <Navigate to="/" replace />;
}
