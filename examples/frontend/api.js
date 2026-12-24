// Calls the API with the HttpOnly login cookies: this code never sees a token.
// A different API address also needs a change to connect-src in nginx.conf.
export const API = 'http://localhost:8080/api/v1';

const MESSAGES = {
  'validation-failed': 'Check the marked fields.',
  'invalid-credentials': 'Wrong username or password.',
  'email-not-verified': 'Confirm your email address first. Check your inbox.',
  'account-suspended': 'This account has been suspended.',
  'invalid-mfa-code': 'That code is wrong or was already used. Enter the current one.',
  'invalid-token': 'This link has expired or was already used.',
  'username-taken': 'This username is taken.',
  'email-taken': 'This email address already has an account.',
  'password-too-short': 'Choose a longer password, at least 15 characters.',
  'password-breached': 'This password is common or appeared in a data breach. Choose a different one.',
  'precondition-failed': 'This was changed somewhere else in the meantime. Reload the page and try again.',
};

/** An RFC 9457 problem. Branch on `type`; `message` is what the user reads. */
export class Problem extends Error {
  constructor(status, problem = {}, headers = new Headers()) {
    const type = (problem.type ?? '').replace('urn:problem:', '');
    const wait = headers.get('Retry-After');
    const trace = headers.get('X-Trace-Id');
    let message = MESSAGES[type] ?? problem.detail ?? 'Something went wrong. Try again.';
    if (wait) message = `Too many attempts. Try again in ${wait} seconds.`;
    if (status >= 500 && trace) message += ` (trace ${trace})`;
    super(message);
    this.status = status;
    this.type = type;
    this.errors = problem.errors ?? [];
  }
}

async function send(method, path, body, headers) {
  try {
    return await fetch(API + path, {
      method,
      credentials: 'include',
      headers: body === undefined ? headers : { 'Content-Type': 'application/json', ...headers },
      body: body === undefined ? undefined : JSON.stringify(body),
    });
  } catch {
    // The browser gives no reason, and it also ends up here when an error response has no CORS headers.
    throw new Problem(0, { detail: `No answer from ${API}. The API may be stopped, or blocking requests after too many attempts.` });
  }
}

/** Sends a request and returns `{ status, data, etag }`, or throws a Problem. */
export async function api(method, path, body, headers = {}) {
  let response = await send(method, path, body, headers);
  if (response.status === 401 && !path.startsWith('/auth/')) {
    // One refresh at a time across all tabs: a refresh token works once, and presenting it twice ends the session.
    const refreshed = await navigator.locks.request('auth-refresh', () => send('POST', '/auth/refresh'));
    if (refreshed.ok) response = await send(method, path, body, headers);
    // A 401 here means the session has ended: keep the first answer, `unauthenticated`. Anything else is the news.
    else if (refreshed.status !== 401) response = refreshed;
  }
  const text = await response.text();
  let data;
  try {
    data = text ? JSON.parse(text) : undefined;
  } catch {
    // Not JSON, e.g. a proxy's error page: the status decides below.
  }
  if (!response.ok) throw new Problem(response.status, data, response.headers);
  return { status: response.status, data, etag: response.headers.get('ETag') };
}
