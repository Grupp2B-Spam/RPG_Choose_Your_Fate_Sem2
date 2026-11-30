import React from "react";
import ReactDOM from "react-dom/client";
import App from "./App";
import { AuthProvider } from "./context/AuthContext";
import { keycloakCallbackPath } from "./api/keycloakIdentity";
import KeycloakAccount from "./pages/login/KeycloakAccount";
import "./App.css";

ReactDOM.createRoot(document.getElementById("root")!).render(
  <React.StrictMode>
    {window.location.pathname === keycloakCallbackPath ? (
      <KeycloakAccount />
    ) : (
      <AuthProvider>
        <App />
      </AuthProvider>
    )}
  </React.StrictMode>
);
