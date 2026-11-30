import { useEffect, useState } from "react";
import {
  loadKeycloakIdentity,
  signOutOfKeycloak,
  type KeycloakIdentity,
} from "../../api/keycloakIdentity";
import "./Login.css";

export default function KeycloakAccount() {
  const [identity, setIdentity] = useState<KeycloakIdentity>();
  const [error, setError] = useState("");

  useEffect(() => {
    let active = true;
    void loadKeycloakIdentity().then(
      (result) => {
        if (active) setIdentity(result);
      },
      (reason: unknown) => {
        if (active) {
          setError(reason instanceof Error ? reason.message : "Keycloak sign-in failed.");
        }
      },
    );
    return () => {
      active = false;
    };
  }, []);

  async function signOut() {
    try {
      await signOutOfKeycloak();
    } catch {
      setError("Keycloak could not sign you out.");
    }
  }

  return (
    <main className="center-content">
      <section aria-labelledby="keycloak-account-title">
        <h1 id="keycloak-account-title">Your Keycloak account</h1>
        {!identity && !error && <p role="status">Signing in with Keycloak…</p>}
        {error && <p role="alert">{error}</p>}
        {identity && (
          <>
            <dl>
              <dt>Username</dt>
              <dd>{identity.username ?? "Unavailable"}</dd>
              <dt>Player identity</dt>
              <dd>{identity.subject}</dd>
              <dt>Issuer</dt>
              <dd>{identity.issuer}</dd>
            </dl>
            <button type="button" onClick={signOut}>Sign out of Keycloak</button>
          </>
        )}
        <p><a href="/">Back to game login</a></p>
      </section>
    </main>
  );
}
