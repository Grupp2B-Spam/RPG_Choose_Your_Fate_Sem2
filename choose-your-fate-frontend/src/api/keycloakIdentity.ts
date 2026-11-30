import Keycloak from "keycloak-js";

export const keycloakCallbackPath = "/auth/callback";

const keycloakUrl =
  import.meta.env.VITE_KEYCLOAK_URL ||
  (import.meta.env.DEV ? "http://localhost:8082" : undefined);

export const keycloakEnabled = Boolean(keycloakUrl);

export interface KeycloakIdentity {
  issuer: string;
  subject: string;
  username: string | null;
}

const keycloak = keycloakUrl
  ? new Keycloak({
      url: keycloakUrl,
      realm: "choose-your-fate",
      clientId: "choose-your-fate-web",
    })
  : undefined;

let identityRequest: Promise<KeycloakIdentity> | undefined;

export function loadKeycloakIdentity() {
  // React StrictMode can mount the callback twice. Exchange the authorization code once.
  return (identityRequest ??= signInAndLoadIdentity());
}

async function signInAndLoadIdentity(): Promise<KeycloakIdentity> {
  if (!keycloak) {
    throw new Error("Keycloak sign-in is unavailable.");
  }

  const authenticated = await keycloak.init({
    onLoad: "login-required",
    redirectUri: new URL(keycloakCallbackPath, window.location.origin).href,
    pkceMethod: "S256",
    checkLoginIframe: false,
  });
  if (!authenticated || !keycloak.token) {
    throw new Error("Keycloak did not return an access token.");
  }

  const response = await fetch("/api/accounts/me", {
    headers: {
      Accept: "application/json",
      Authorization: `Bearer ${keycloak.token}`,
    },
    redirect: "error",
  });
  if (response.status === 401) {
    throw new Error("AccountManager rejected your access token.");
  }
  if (!response.ok) {
    throw new Error("AccountManager could not load your identity.");
  }

  return response.json();
}

export function signOutOfKeycloak() {
  return keycloak?.logout({ redirectUri: `${window.location.origin}/` });
}
