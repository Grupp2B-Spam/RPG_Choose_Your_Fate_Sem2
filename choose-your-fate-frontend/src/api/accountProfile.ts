export const accountLoginPath = "/oauth2/authorization/keycloak";
export const accountLoginEnabled =
  (import.meta.env.VITE_ACCOUNT_LOGIN ?? String(import.meta.env.DEV)) === "true";

export interface AccountProfile {
  issuer: string;
  subject: string;
  username: string | null;
  profile: {
    accountId: string;
    displayName: string;
    legacyAccountId: number | null;
  } | null;
}

interface CsrfToken {
  headerName: string;
  parameterName: string;
  token: string;
}

async function readAccountResponse<T>(response: Response, failureMessage: string): Promise<T> {
  if (response.status === 401) {
    throw new Error("Your session has ended. Go back to the login page and sign in again.");
  }
  if (!response.ok) {
    throw new Error(failureMessage);
  }
  return response.json();
}

export async function loadAccountProfile() {
  const response = await fetch("/api/accounts/me", { redirect: "error" });
  return readAccountResponse<AccountProfile>(response, "Your profile could not be loaded.");
}

export async function saveAccountProfile(displayName: string) {
  const csrf = await loadCsrfToken();
  const response = await fetch("/api/accounts/me", {
    method: "PUT",
    headers: {
      "Content-Type": "application/json",
      [csrf.headerName]: csrf.token,
    },
    body: JSON.stringify({ displayName }),
    redirect: "error",
  });
  return readAccountResponse<AccountProfile>(response, "Your profile could not be saved.");
}

async function loadCsrfToken() {
  const response = await fetch("/api/accounts/csrf", { redirect: "error" });
  return readAccountResponse<CsrfToken>(response, "Your session could not be checked.");
}

export async function signOutOfAccount() {
  const csrf = await loadCsrfToken();
  const form = document.createElement("form");
  form.method = "post";
  form.action = "/auth/keycloak/logout";
  form.hidden = true;
  const input = document.createElement("input");
  input.type = "hidden";
  input.name = csrf.parameterName;
  input.value = csrf.token;
  form.append(input);
  document.body.append(form);
  form.requestSubmit();
}
