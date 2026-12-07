export const accountLoginPath = "/oauth2/authorization/keycloak";

export interface AccountProfile {
  issuer: string;
  subject: string;
  username: string | null;
  email: string | null;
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
  const response = await fetch("/api/accounts/me", { credentials: "same-origin", redirect: "error" });
  return readAccountResponse<AccountProfile>(response, "Your profile could not be loaded.");
}

async function loadCsrfToken() {
  const response = await fetch("/api/accounts/csrf", { credentials: "same-origin", redirect: "error" });
  return readAccountResponse<CsrfToken>(response, "Your session could not be checked.");
}

export async function signOutOfAccount() {
  const csrf = await loadCsrfToken();
  sessionStorage.removeItem("characterId");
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
