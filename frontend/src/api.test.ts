import { afterEach, describe, expect, it, vi } from "vitest";
import {
  ApiError,
  authorizeWithPin,
  changePin,
  createPin,
  createDemoRecipient,
  createRandomPixKey,
  currentUser,
  deposit,
  forgetCsrf,
  getBalance,
  getStatement,
  getStatementPage,
  isUuid,
  listPixKeys,
  login,
  logout,
  lookupPixRecipient,
  onSessionEnd,
  register,
  registerPixKey,
  removePixKey,
  sendPix,
  transfer,
  withdraw,
} from "./api";
import { TEST_CSRF, withCsrf } from "./testing/csrf";

const A = "11111111-1111-4111-8111-111111111111";
const B = "22222222-2222-4222-8222-222222222222";
const CSRF = { [TEST_CSRF.headerName]: TEST_CSRF.token };

const respond = (status: number, body?: unknown) =>
  new Response(body === undefined ? null : JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
  });

// O mock devolvido só enxerga as chamadas da operação; GET /auth/csrf é respondido por withCsrf.
function stub(fetchMock: ReturnType<typeof vi.fn>) {
  vi.stubGlobal("fetch", withCsrf(fetchMock));
  return fetchMock;
}

function reply(status: number, body?: unknown) {
  return stub(vi.fn().mockImplementation(async () => respond(status, body)));
}

function problem(status: number, code: string, detail = "") {
  return reply(status, { status, code, detail });
}

async function failure(promise: Promise<unknown>): Promise<ApiError> {
  const error = await promise.then(
    () => {
      throw new Error("a chamada deveria falhar");
    },
    (e: unknown) => e,
  );
  expect(error).toBeInstanceOf(ApiError);
  return error as ApiError;
}

afterEach(() => {
  forgetCsrf();
  vi.unstubAllGlobals();
});

describe("requisições", () => {
  it.each(["caller", "timeout"] as const)(
    "cancels a statement page through the %s signal",
    async (source) => {
      const caller = new AbortController();
      const deadline = new AbortController();
      const timeout = vi
        .spyOn(AbortSignal, "timeout")
        .mockReturnValue(deadline.signal);
      try {
        const fetchMock = stub(
          vi.fn(
            (_url: string, init?: RequestInit) =>
              new Promise<Response>((_resolve, reject) => {
                const signal = init?.signal;
                if (!signal) {
                  reject(new Error("Missing request signal"));
                  return;
                }
                if (signal.aborted) reject(signal.reason);
                else
                  signal.addEventListener(
                    "abort",
                    () => reject(signal.reason),
                    { once: true },
                  );
              }),
          ),
        );
        const result = failure(getStatementPage(A, { signal: caller.signal }));
        expect(fetchMock).toHaveBeenCalledOnce();
        const fetchSignal = fetchMock.mock.calls[0][1]?.signal;
        expect(fetchSignal?.aborted).toBe(false);
        expect(timeout).toHaveBeenCalledWith(15_000);
        (source === "caller" ? caller : deadline).abort();
        expect(fetchSignal?.aborted).toBe(true);
        expect(await result).toMatchObject({
          kind: "network",
          uncertain: false,
        });
        expect((source === "caller" ? deadline : caller).signal.aborted).toBe(
          false,
        );
      } finally {
        timeout.mockRestore();
      }
    },
  );

  it("cria a conta de teste com POST /api/auth/register, sem guardar a senha", async () => {
    const user = {
      accountId: A,
      email: "ana@nimbo.test",
      holderName: "Ana Nuvem",
    };
    const fetchMock = reply(201, user);
    const data = {
      email: "ana@nimbo.test",
      holderName: "Ana Nuvem",
      password: "nuvem-de-teste-42",
      passwordConfirmation: "nuvem-de-teste-42",
    };
    await expect(register(data)).resolves.toEqual(user);
    expect(fetchMock).toHaveBeenCalledWith(
      "/api/auth/register",
      expect.objectContaining({ method: "POST" }),
    );
    const init = fetchMock.mock.calls[0][1];
    expect(JSON.parse(init.body)).toEqual(data);
    expect(init.headers).toEqual({
      "Content-Type": "application/json",
      ...CSRF,
    });
    expect(init.credentials).toBe("same-origin");
    expect(init.cache).toBe("no-store");
    // A senha só vai no corpo: nunca na URL.
    expect(fetchMock.mock.calls[0][0]).not.toContain("nuvem");
  });

  it("envia depósito e saque em centavos inteiros", async () => {
    const fetchMock = reply(200, {});
    await deposit(A, 1050);
    await withdraw(A, 25, "tok-saque");
    expect(fetchMock.mock.calls[0][0]).toBe(`/api/accounts/${A}/deposits`);
    expect(fetchMock.mock.calls[0][1].body).toBe('{"amountCents":1050}');
    // Crédito de teste não leva token de autorização (só o CSRF da sessão).
    expect(fetchMock.mock.calls[0][1].headers).toEqual({
      "Content-Type": "application/json",
      "Idempotency-Key": expect.any(String),
      ...CSRF,
    });
    expect(fetchMock.mock.calls[1][0]).toBe(`/api/accounts/${A}/withdrawals`);
    expect(fetchMock.mock.calls[1][1].body).toBe('{"amountCents":25}');
    expect(fetchMock.mock.calls[1][1].headers).toEqual({
      "Content-Type": "application/json",
      "X-Nimbo-Authorization": "tok-saque",
      "Idempotency-Key": expect.any(String),
      ...CSRF,
    });
  });

  it("mantém a chave após perder a resposta e gera outra só depois de concluir", async () => {
    const fetchMock = stub(
      vi
        .fn()
        .mockRejectedValueOnce(new TypeError("Failed to fetch"))
        .mockImplementation(async () => respond(200, { transactionId: A })),
    );
    const amount = 98765;
    expect((await failure(deposit(A, amount))).uncertain).toBe(true);
    await deposit(A, amount);
    await deposit(A, amount);
    const ids = fetchMock.mock.calls.map(
      ([, init]) => init.headers["Idempotency-Key"],
    );
    expect(ids[0]).toMatch(/^[0-9a-f-]{36}$/);
    expect(ids[1]).toBe(ids[0]);
    expect(ids[2]).not.toBe(ids[0]);
  });

  it("mantém a identificação do Pix mesmo com nova confirmação", async () => {
    const fetchMock = stub(
      vi
        .fn()
        .mockRejectedValueOnce(new TypeError("Failed to fetch"))
        .mockImplementation(async () => respond(200, { transactionId: B })),
    );
    const pix = { key: "retry@nimbo.test", keyId: B, amountCents: 1234 };
    expect((await failure(sendPix(A, pix, "primeiro-token"))).uncertain).toBe(
      true,
    );
    await sendPix(A, pix, "segundo-token");
    const calls = fetchMock.mock.calls;
    expect(calls[0][1].headers["Idempotency-Key"]).toBe(
      calls[1][1].headers["Idempotency-Key"],
    );
    expect(calls[1][1].headers["X-Nimbo-Authorization"]).toBe("segundo-token");
  });

  it("recupera a chave salva depois de recarregar a página", async () => {
    const storage = new Map<string, string>();
    vi.stubGlobal("window", {});
    vi.stubGlobal("localStorage", {
      getItem: (key: string) => storage.get(key) ?? null,
      setItem: (key: string, value: string) => storage.set(key, value),
      removeItem: (key: string) => storage.delete(key),
    });
    const fetchMock = stub(
      vi
        .fn()
        .mockRejectedValueOnce(new TypeError("Failed to fetch"))
        .mockImplementation(async () => respond(200, { transactionId: A })),
    );
    expect((await failure(deposit(A, 45678))).uncertain).toBe(true);
    expect(storage.size).toBe(1);
    expect([...storage.keys()][0]).not.toContain("45678");
    vi.resetModules();
    const fresh = await import("./api");
    await fresh.deposit(A, 45678);
    expect(fetchMock.mock.calls[0][1].headers["Idempotency-Key"]).toBe(
      fetchMock.mock.calls[1][1].headers["Idempotency-Key"],
    );
    expect(storage.size).toBe(0);
  });

  it("envia transferência com origem, destino e valor", async () => {
    const fetchMock = reply(200, {});
    await transfer(A, B, 3000, "tok");
    expect(fetchMock.mock.calls[0][1].headers["X-Nimbo-Authorization"]).toBe(
      "tok",
    );
    expect(fetchMock.mock.calls[0][0]).toBe("/api/transfers");
    expect(JSON.parse(fetchMock.mock.calls[0][1].body)).toEqual({
      fromAccountId: A,
      toAccountId: B,
      amountCents: 3000,
    });
  });

  it("lê o extrato", async () => {
    const statement = { accountId: A, balanceCents: 500, transactions: [] };
    reply(200, statement);
    await expect(getStatement(A)).resolves.toEqual(statement);
  });
});

describe("erros", () => {
  it("saldo insuficiente", async () => {
    problem(422, "INSUFFICIENT_FUNDS");
    const e = await failure(withdraw(A, 999, "tok"));
    expect(e.kind).toBe("insufficient_funds");
    expect(e.message).toBe("Saldo insuficiente para esta operação.");
    expect(e.uncertain).toBe(false);
  });

  it("transferência para a própria conta", async () => {
    problem(422, "SELF_TRANSFER");
    expect((await failure(transfer(A, A, 1, "tok"))).kind).toBe(
      "self_transfer",
    );
  });

  it("limite de saldo", async () => {
    problem(422, "BALANCE_LIMIT_EXCEEDED");
    expect((await failure(deposit(A, 1))).message).toContain(
      "R$ 21.474.836,47",
    );
  });

  it("distingue destinatário inexistente", async () => {
    problem(404, "ACCOUNT_NOT_FOUND", `Account ${B} was not found.`);
    const e = await failure(transfer(A, B.toUpperCase(), 1, "tok"));
    expect(e.kind).toBe("recipient_not_found");
    expect(e.message).toContain("conta de destino");
  });

  it("origem inexistente na transferência", async () => {
    problem(404, "ACCOUNT_NOT_FOUND", `Account ${A} was not found.`);
    const e = await failure(transfer(A, B, 1, "tok"));
    expect(e.kind).toBe("not_found");
  });

  it("404 sem corpo no saldo", async () => {
    reply(404);
    expect((await failure(getBalance(A))).kind).toBe("not_found");
  });

  it("valor recusado pela API", async () => {
    problem(400, "INVALID_AMOUNT");
    expect((await failure(deposit(A, 0))).kind).toBe("invalid");
  });

  it("falha de rede numa operação fica marcada como incerta", async () => {
    stub(vi.fn().mockRejectedValue(new TypeError("Failed to fetch")));
    const e = await failure(deposit(A, 100));
    expect(e.kind).toBe("network");
    expect(e.uncertain).toBe(true);
  });

  it("falha de rede ao buscar o CSRF não é incerta: a operação nem saiu", async () => {
    const fetchMock = vi
      .fn()
      .mockRejectedValue(new TypeError("Failed to fetch"));
    vi.stubGlobal("fetch", fetchMock);
    const e = await failure(deposit(A, 100));
    expect(e.kind).toBe("network");
    expect(e.uncertain).toBe(false);
    expect(fetchMock).toHaveBeenCalledOnce();
    expect(fetchMock.mock.calls[0][0]).toBe("/api/auth/csrf");
  });

  it("falha de rede numa consulta não é incerta", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn().mockRejectedValue(new TypeError("Failed to fetch")),
    );
    const e = await failure(getStatement(A));
    expect(e.kind).toBe("network");
    expect(e.uncertain).toBe(false);
  });

  it("erro do proxy com a API fora do ar", async () => {
    stub(vi.fn().mockResolvedValue(new Response("", { status: 500 })));
    const e = await failure(transfer(A, B, 100, "tok"));
    expect(e.kind).toBe("server");
    expect(e.uncertain).toBe(true);
  });
});

describe("Pix simulado", () => {
  it("cadastra, lista, gera e remove chaves", async () => {
    const fetchMock = reply(201, {});
    await registerPixKey(A, "11900000083", "CPF");
    await registerPixKey(A, "ana@nimbo.test");
    await createRandomPixKey(A);
    await listPixKeys(A);
    expect(fetchMock.mock.calls[0][0]).toBe(`/api/accounts/${A}/pix-keys`);
    expect(JSON.parse(fetchMock.mock.calls[0][1].body)).toEqual({
      key: "11900000083",
      type: "CPF",
    });
    expect(JSON.parse(fetchMock.mock.calls[1][1].body)).toEqual({
      key: "ana@nimbo.test",
    });
    expect(fetchMock.mock.calls[2][0]).toBe(
      `/api/accounts/${A}/pix-keys/random`,
    );
    expect(fetchMock.mock.calls[2][1].method).toBe("POST");
    expect(fetchMock.mock.calls[3][1].method).toBeUndefined();
  });

  it("remoção com 204 sem corpo", async () => {
    const fetchMock = stub(
      vi.fn().mockResolvedValue(new Response(null, { status: 204 })),
    );
    await expect(removePixKey(A, B)).resolves.toBeUndefined();
    expect(fetchMock.mock.calls[0][0]).toBe(`/api/accounts/${A}/pix-keys/${B}`);
    expect(fetchMock.mock.calls[0][1].method).toBe("DELETE");
  });

  it("consulta o destinatário codificando a chave na URL e recebe o keyId", async () => {
    const fetchMock = reply(200, {
      keyId: B,
      holderName: "Lia Cirro",
      keyType: "PHONE",
      key: "+5511987654321",
    });
    const recipient = await lookupPixRecipient(A, "+5511987654321", "PHONE");
    expect(fetchMock.mock.calls[0][0]).toBe(
      `/api/accounts/${A}/pix/recipient?key=%2B5511987654321&type=PHONE`,
    );
    expect(recipient.keyId).toBe(B);
  });

  it("envia Pix com chave, keyId consultado, valor e descrição", async () => {
    const fetchMock = reply(200, {});
    await sendPix(
      A,
      {
        key: "ana@nimbo.test",
        keyType: "EMAIL",
        keyId: B,
        amountCents: 1050,
        description: "Almoço",
      },
      "tok-pix",
    );
    expect(fetchMock.mock.calls[0][0]).toBe(`/api/accounts/${A}/pix/transfers`);
    // O token vai só no header: nunca na URL nem no corpo.
    expect(fetchMock.mock.calls[0][1].headers["X-Nimbo-Authorization"]).toBe(
      "tok-pix",
    );
    expect(fetchMock.mock.calls[0][0]).not.toContain("tok-pix");
    expect(fetchMock.mock.calls[0][1].body).not.toContain("tok-pix");
    expect(JSON.parse(fetchMock.mock.calls[0][1].body)).toEqual({
      key: "ana@nimbo.test",
      keyType: "EMAIL",
      keyId: B,
      amountCents: 1050,
      description: "Almoço",
    });
  });

  it("cria destinatário de exemplo", async () => {
    const fetchMock = reply(201, { holderName: "Nina Brisa", keys: [] });
    await expect(createDemoRecipient()).resolves.toEqual({
      holderName: "Nina Brisa",
      keys: [],
    });
    expect(fetchMock.mock.calls[0][0]).toBe("/api/pix/demo-recipients");
  });

  it.each([
    [404, "PIX_KEY_NOT_FOUND", "pix_key_not_found"],
    [409, "PIX_KEY_CHANGED", "pix_key_changed"],
    [400, "PIX_KEY_ID_REQUIRED", "pix_key_changed"],
    [400, "INVALID_PIX_KEY", "pix_key_invalid"],
    [400, "AMBIGUOUS_PIX_KEY", "pix_key_ambiguous"],
    [409, "PIX_KEY_ALREADY_REGISTERED", "pix_key_taken"],
    [422, "PIX_KEY_LIMIT_REACHED", "pix_key_limit"],
    [429, "DEMO_RECIPIENT_LIMIT_REACHED", "throttled"],
    [429, "DEMO_CAPACITY_REACHED", "throttled"],
    [429, "EDGE_RATE_LIMIT", "throttled"],
    [400, "INVALID_DESCRIPTION", "invalid"],
  ])("%i %s → %s", async (status, code, kind) => {
    problem(status, code);
    const e = await failure(
      sendPix(A, { key: "x@nimbo.test", keyId: B, amountCents: 1 }, "tok"),
    );
    expect(e.kind).toBe(kind);
    expect(e.uncertain).toBe(false);
  });
});

describe("segurança", () => {
  it("pede autorização com o PIN no corpo, nunca na URL", async () => {
    const fetchMock = reply(201, { token: "t", expiresAt: "", method: "PIN" });
    const operation = { type: "WITHDRAWAL" as const, amountCents: 100 };
    await authorizeWithPin(A, "246810", operation);
    expect(fetchMock.mock.calls[0][0]).toBe(
      `/api/accounts/${A}/security/authorizations`,
    );
    expect(fetchMock.mock.calls[0][0]).not.toContain("246810");
    expect(JSON.parse(fetchMock.mock.calls[0][1].body)).toEqual({
      pin: "246810",
      operation,
    });
  });

  it.each([
    [
      403,
      { code: "PIN_INCORRECT", remainingAttempts: 3 },
      "pin_incorrect",
      "PIN incorreto. Restam 3 tentativas.",
    ],
    [
      403,
      { code: "PIN_INCORRECT", remainingAttempts: 1 },
      "pin_incorrect",
      "PIN incorreto. Resta 1 tentativa.",
    ],
    [
      429,
      { code: "PIN_LOCKED", retryAfterSeconds: 300 },
      "pin_locked",
      "Muitas tentativas erradas. Por segurança, a confirmação está bloqueada por cerca de 5 min.",
    ],
    [
      409,
      { code: "PIN_NOT_CONFIGURED" },
      "pin_not_configured",
      "Cadastre o PIN de movimentação antes de confirmar.",
    ],
    [
      400,
      { code: "WEAK_PIN" },
      "pin_invalid",
      "Evite dígitos repetidos, sequências e padrões como 111111, 123456, 121212, 123123 e 112233.",
    ],
    [
      403,
      { code: "AUTHORIZATION_EXPIRED" },
      "authorization",
      "A confirmação expirou. Nada foi enviado. Confirme de novo.",
    ],
    [
      403,
      { code: "AUTHORIZATION_ALREADY_USED" },
      "authorization",
      "Essa confirmação já foi usada. Nada foi enviado de novo.",
    ],
    [
      403,
      { code: "AUTHORIZATION_MISMATCH" },
      "authorization",
      "A confirmação não vale para esta operação. Nada foi enviado. Confirme de novo.",
    ],
    [
      401,
      { code: "AUTHORIZATION_REQUIRED" },
      "authorization",
      "A confirmação não vale para esta operação. Nada foi enviado. Confirme de novo.",
    ],
    [
      403,
      { code: "WEBAUTHN_FAILED" },
      "device_failed",
      "Não foi possível confirmar com o aparelho. Use o PIN.",
    ],
  ])("%i %o → %s", async (status, body, kind, message) => {
    reply(status, { status, detail: "", ...body });
    const e = await failure(
      authorizeWithPin(A, "246810", { type: "WITHDRAWAL", amountCents: 1 }),
    );
    expect(e.kind).toBe(kind);
    expect(e.message).toBe(message);
    expect(e.uncertain).toBe(false);
  });

  it("cadastra e troca o PIN", async () => {
    const fetchMock = reply(201, {});
    await createPin(A, "246810", "246810");
    await changePin(A, "246810", "135792", "135792");
    expect(fetchMock.mock.calls[0][0]).toBe(`/api/accounts/${A}/security/pin`);
    expect(fetchMock.mock.calls[1][1].method).toBe("PUT");
    expect(JSON.parse(fetchMock.mock.calls[1][1].body)).toEqual({
      currentPin: "246810",
      newPin: "135792",
      newPinConfirmation: "135792",
    });
  });
});

describe("sessão", () => {
  const USER = {
    accountId: A,
    email: "ana@nimbo.test",
    holderName: "Ana Nuvem",
  };

  it("restaura a sessão com GET /api/auth/me sem buscar CSRF", async () => {
    const fetchMock = vi.fn().mockResolvedValue(respond(200, USER));
    vi.stubGlobal("fetch", fetchMock);
    await expect(currentUser()).resolves.toEqual(USER);
    expect(fetchMock).toHaveBeenCalledOnce();
    expect(fetchMock.mock.calls[0][0]).toBe("/api/auth/me");
    expect(fetchMock.mock.calls[0][1].credentials).toBe("same-origin");
  });

  it("login manda e-mail e senha só no corpo e troca o CSRF depois", async () => {
    const csrfCalls: string[] = [];
    let token = "antes-do-login";
    const fetchMock = vi
      .fn()
      .mockImplementation(async (url: string, init?: RequestInit) => {
        if (url === "/api/auth/csrf") {
          csrfCalls.push(token);
          return respond(200, { headerName: "X-CSRF-TOKEN", token });
        }
        const headers = (init?.headers ?? {}) as Record<string, string>;
        if (url === "/api/auth/login") {
          expect(headers["X-CSRF-TOKEN"]).toBe("antes-do-login");
          // O servidor gira o token junto com a sessão.
          token = "depois-do-login";
          return respond(200, USER);
        }
        expect(headers["X-CSRF-TOKEN"]).toBe("depois-do-login");
        return respond(200, {});
      });
    vi.stubGlobal("fetch", fetchMock);

    await expect(login("ana@nimbo.test", "nuvem-de-teste-42")).resolves.toEqual(
      USER,
    );
    const loginCall = fetchMock.mock.calls.find(
      ([url]) => url === "/api/auth/login",
    )!;
    expect(loginCall[0]).not.toContain("nuvem");
    expect(JSON.parse(loginCall[1].body)).toEqual({
      email: "ana@nimbo.test",
      password: "nuvem-de-teste-42",
    });

    await deposit(A, 100);
    expect(csrfCalls).toEqual(["antes-do-login", "depois-do-login"]);
  });

  it("senha errada vira mensagem genérica", async () => {
    problem(401, "INVALID_CREDENTIALS");
    const e = await failure(login("ana@nimbo.test", "senha-errada-00"));
    expect(e.kind).toBe("credentials");
    expect(e.message).toBe("E-mail ou senha incorretos.");
  });

  it("muitas tentativas informam a espera", async () => {
    reply(429, {
      status: 429,
      code: "LOGIN_THROTTLED",
      retryAfterSeconds: 900,
    });
    const e = await failure(login("ana@nimbo.test", "senha-errada-00"));
    expect(e.kind).toBe("throttled");
    expect(e.message).toContain("cerca de 15 min");
    expect(e.info.retryAfterSeconds).toBe(900);
  });

  it("e-mail recusado no cadastro não confirma se ele existe", async () => {
    problem(409, "REGISTRATION_REJECTED");
    const e = await failure(
      register({
        email: "ana@nimbo.test",
        holderName: "Ana Nuvem",
        password: "nuvem-de-teste-42",
        passwordConfirmation: "nuvem-de-teste-42",
      }),
    );
    expect(e.kind).toBe("email_taken");
    expect(e.message).not.toContain("já existe");
  });

  it("logout usa POST com CSRF e esquece o token mesmo se falhar", async () => {
    const fetchMock = stub(
      vi.fn().mockResolvedValue(new Response(null, { status: 204 })),
    );
    await expect(logout()).resolves.toBeUndefined();
    expect(fetchMock.mock.calls[0][0]).toBe("/api/auth/logout");
    expect(fetchMock.mock.calls[0][1].method).toBe("POST");
    expect(fetchMock.mock.calls[0][1].headers).toEqual(CSRF);

    const csrfFetches = vi
      .fn()
      .mockImplementation(async (url: string) =>
        url === "/api/auth/csrf"
          ? respond(200, TEST_CSRF)
          : Promise.reject(new TypeError("Failed to fetch")),
      );
    vi.stubGlobal("fetch", csrfFetches);
    await failure(logout());
    await failure(logout());
    // Cada logout buscou um token novo: o anterior foi descartado.
    expect(
      csrfFetches.mock.calls.filter(([url]) => url === "/api/auth/csrf"),
    ).toHaveLength(2);
  });

  it("token CSRF recusado: busca outro e tenta uma única vez de novo", async () => {
    let csrfServed = 0;
    const fetchMock = vi.fn().mockImplementation(async (url: string) => {
      if (url === "/api/auth/csrf")
        return respond(200, {
          headerName: "X-CSRF-TOKEN",
          token: `t${++csrfServed}`,
        });
      return respond(403, { status: 403, code: "CSRF_INVALID" });
    });
    vi.stubGlobal("fetch", fetchMock);
    const e = await failure(deposit(A, 100));
    expect(e.code).toBe("CSRF_INVALID");
    expect(e.kind).toBe("forbidden");
    const posts = fetchMock.mock.calls.filter(
      ([url]) => url !== "/api/auth/csrf",
    );
    expect(posts).toHaveLength(2);
    expect(posts[0][1].headers["X-CSRF-TOKEN"]).toBe("t1");
    expect(posts[1][1].headers["X-CSRF-TOKEN"]).toBe("t2");
    expect(posts[0][1].headers["Idempotency-Key"]).toBe(
      posts[1][1].headers["Idempotency-Key"],
    );
  });

  it("401 avisa que a sessão terminou e descarta o CSRF", async () => {
    const ended = vi.fn();
    const stop = onSessionEnd(ended);
    try {
      problem(401, "AUTHENTICATION_REQUIRED");
      const e = await failure(getStatement(A));
      expect(e.kind).toBe("unauthenticated");
      expect(ended).toHaveBeenCalledOnce();

      // O próximo envio precisa de um token novo.
      const fetchMock = vi
        .fn()
        .mockImplementation(async (url: string) =>
          url === "/api/auth/csrf" ? respond(200, TEST_CSRF) : respond(200, {}),
        );
      vi.stubGlobal("fetch", fetchMock);
      await deposit(A, 1);
      expect(fetchMock.mock.calls[0][0]).toBe("/api/auth/csrf");
    } finally {
      stop();
    }
    problem(401, "AUTHENTICATION_REQUIRED");
    await failure(getStatement(A));
    expect(ended).toHaveBeenCalledOnce();
  });

  it("conta de outra pessoa vira 403 sem detalhes", async () => {
    problem(403, "ACCESS_DENIED");
    const e = await failure(getStatement(B));
    expect(e.kind).toBe("forbidden");
    expect(e.message).toBe("Esta conta não pertence à sessão atual.");
  });
});

describe("isUuid", () => {
  it("aceita UUIDs com espaços nas pontas e maiúsculas", () => {
    expect(isUuid(A)).toBe(true);
    expect(isUuid(` ${B.toUpperCase()} `)).toBe(true);
  });

  it.each(["", "abc", A.slice(0, -1), `${A}0`, A.replaceAll("-", "")])(
    'recusa "%s"',
    (value) => {
      expect(isUuid(value)).toBe(false);
    },
  );
});
