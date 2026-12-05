// Browser authentication is the AccountManager session cookie. The gateway verifies
// that session and forwards the Keycloak access token to supported services.
type ApiOptions = { version?: string };

async function request(apiPath: string, method: string, body?: unknown, options?: ApiOptions): Promise<Response> {
  const response = await fetch(`/choose-your-fate/${apiPath}`, {
    method,
    credentials: "same-origin",
    headers: {
      "Content-Type": "application/json",
      "X-Requested-With": "XMLHttpRequest",
      "X-API-VERSION": options?.version ?? "1",
    },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  if (!response.ok) {
    if (response.status === 401) throw new Error("Your session has ended. Please sign in again.");
    if (response.status === 403) throw new Error("You do not have access to this resource.");
    if (response.status === 503) throw new Error("This service is not available yet.");
    throw new Error(`Request failed (${response.status}).`);
  }
  return response;
}

export async function apiGet(apiPath: string) {
  return (await request(apiPath, "GET")).json();
}

export async function apiPost(apiPath: string, body: unknown, options?: ApiOptions) {
  return (await request(apiPath, "POST", body, options)).json();
}

export async function apiPut(apiPath: string, body?: unknown) {
  return (await request(apiPath, "PUT", body)).json();
}

// The legacy registration screen is no longer routed; registration belongs to Keycloak.
export async function register(_username: string, _email: string, _password: string): Promise<void> {
  throw new Error("Register through Keycloak.");
}
