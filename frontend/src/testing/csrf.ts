// Só para testes: imita o CSRF do servidor em volta de um fetch falso.
// Responde GET /api/auth/csrf e recusa (403 CSRF_INVALID) qualquer mutação sem o cabeçalho certo,
// como o Spring Security faz. O resto vai para o mock do próprio teste.

import type { vi } from "vitest";

type Mock = ReturnType<typeof vi.fn>;

export const TEST_CSRF = { headerName: "X-CSRF-TOKEN", token: "csrf-de-teste" };

type FetchLike = (
  url: string,
  init?: RequestInit,
) => Promise<Response> | Response | undefined;

const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
  });

// Aceita função comum ou vi.fn() (cujo tipo também admite `new`).
export function withCsrf(handler: FetchLike | Mock) {
  const next = handler as FetchLike;
  return async (url: string, init?: RequestInit): Promise<Response> => {
    if (url === "/api/auth/csrf") return json(200, TEST_CSRF);
    const method = init?.method ?? "GET";
    const headers = (init?.headers ?? {}) as Record<string, string>;
    if (method !== "GET" && headers[TEST_CSRF.headerName] !== TEST_CSRF.token) {
      return json(403, {
        status: 403,
        code: "CSRF_INVALID",
        detail: "Missing or invalid CSRF token.",
      });
    }
    return (await next(url, init)) as Response;
  };
}
