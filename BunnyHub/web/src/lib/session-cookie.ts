/** Names and shapes of the login cookies (sections 7.1, 7.2). No secrets here: the proxy reads it too. */
export const SESSION_COOKIE = "__Host-bn_session";
export const LOGIN_COOKIE = "__Host-bn_login";
/** A session token is 43 base64url characters; anything else is ignored before any lookup. */
export const SESSION_TOKEN = /^[A-Za-z0-9_-]{43}$/;

/** Where a login may return to; anything else goes to the servers list. */
export function safeNext(next: string | null | undefined): string {
  return next && /^(\/dashboard(\/[0-9]{17,20}(\/(free-games|deals|roles|setup))?)?|\/account(\/[a-z]{1,20})?)$/.test(next) ? next : "/dashboard";
}
