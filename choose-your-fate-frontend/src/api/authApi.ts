// Browser authentication is the AccountManager session cookie. The gateway verifies
// that session and forwards the Keycloak access token to supported services.
type ApiOptions = { version?: string; signal?: AbortSignal };

async function request(apiPath: string, method: string, body?: unknown, options?: ApiOptions): Promise<Response> {
  // Domain paths keep their existing prefix; SceneManager exposes /scenes directly.
  const path = apiPath.startsWith("/") ? apiPath : `/choose-your-fate/${apiPath}`;
  if (path.startsWith("//") || path.includes("://")) throw new Error("Use a same-origin API path.");
  const response = await fetch(path, {
    method,
    credentials: "same-origin",
    redirect: "error",
    signal: options?.signal,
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

export async function apiGet<T>(apiPath: string, options?: ApiOptions): Promise<T> {
  return readJson<T>(await request(apiPath, "GET", undefined, options));
}

export async function apiPost<T>(apiPath: string, body: unknown, options?: ApiOptions): Promise<T> {
  return readJson<T>(await request(apiPath, "POST", body, options));
}

async function readJson<T>(response: Response): Promise<T> {
  if (!response.headers.get("Content-Type")?.includes("application/json")) {
    throw new Error("The API returned an unexpected response. Check that the gateway is running.");
  }
  return response.json();
}
