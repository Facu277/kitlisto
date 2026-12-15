import { render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { CSRF, SYNTHETIC_ME, installFakeFetch, json, noContent, problem } from "@/test/fake-fetch";
import { SESSION_EXPIRED_EVENT } from "@/lib/api";
import { SessionGate, useSession } from "./SessionGate";

const replace = vi.fn();
// Router estable, como el de Next (un objeto nuevo por render relanzaría los efectos).
const router = { replace, push: vi.fn() };
vi.mock("next/navigation", () => ({ usePathname: () => "/", useRouter: () => router }));

function Child() {
  const me = useSession();
  return <p>Contenido para {me.displayName}</p>;
}

function renderGate() {
  return render(
    <SessionGate>
      <Child />
    </SessionGate>,
  );
}

describe("SessionGate", () => {
  beforeEach(() => {
    replace.mockReset();
  });

  it("con sesión muestra librería, rol y el contenido", async () => {
    installFakeFetch({ "GET /api/v1/auth/me": json(200, SYNTHETIC_ME) });
    renderGate();

    expect(await screen.findByText("Contenido para Dueña Ejemplo")).toBeInTheDocument();
    expect(screen.getByText("Librería Ejemplo Norte")).toBeInTheDocument();
    expect(screen.getByText(/Propietario\/a/)).toBeInTheDocument();
  });

  it("si la sesión vence durante el uso, lleva al login con el aviso", async () => {
    installFakeFetch({ "GET /api/v1/auth/me": json(200, SYNTHETIC_ME) });
    renderGate();
    await screen.findByText("Contenido para Dueña Ejemplo");

    window.dispatchEvent(new Event(SESSION_EXPIRED_EVENT));
    expect(replace).toHaveBeenCalledWith("/login?sesion=vencida");
  });

  it("sin sesión (401) redirige a /login y no muestra contenido", async () => {
    installFakeFetch({ "GET /api/v1/auth/me": problem(401, "UNAUTHENTICATED") });
    renderGate();

    await waitFor(() => expect(replace).toHaveBeenCalledWith("/login"));
    expect(screen.queryByText(/Contenido para/)).not.toBeInTheDocument();
  });

  it("ante un error del servidor ofrece reintentar", async () => {
    let fail = true;
    installFakeFetch({
      "GET /api/v1/auth/me": () => (fail ? problem(500, "INTERNAL_ERROR") : json(200, SYNTHETIC_ME)),
    });
    renderGate();

    expect(await screen.findByText("No pudimos cargar tu sesión.")).toBeInTheDocument();
    fail = false;
    await userEvent.setup().click(screen.getByRole("button", { name: "Reintentar" }));

    expect(await screen.findByText("Contenido para Dueña Ejemplo")).toBeInTheDocument();
    expect(replace).not.toHaveBeenCalled();
  });

  it("cerrar sesión llama al backend con CSRF y redirige a /login", async () => {
    const { calls } = installFakeFetch({
      "GET /api/v1/auth/me": json(200, SYNTHETIC_ME),
      "GET /api/v1/auth/csrf": json(200, CSRF),
      "POST /api/v1/auth/logout": noContent(),
    });
    renderGate();

    await userEvent.setup().click(await screen.findByRole("button", { name: "Cerrar sesión" }));

    await waitFor(() => expect(replace).toHaveBeenCalledWith("/login"));
    const post = calls.find((c) => c.method === "POST");
    expect((post?.init.headers as Record<string, string>)["X-XSRF-TOKEN"]).toBe(CSRF.token);
  });

  it("si el cierre de sesión falla lo informa y no redirige", async () => {
    installFakeFetch({
      "GET /api/v1/auth/me": json(200, SYNTHETIC_ME),
      "GET /api/v1/auth/csrf": json(200, CSRF),
      "POST /api/v1/auth/logout": problem(500, "INTERNAL_ERROR"),
    });
    renderGate();

    await userEvent.setup().click(await screen.findByRole("button", { name: "Cerrar sesión" }));

    expect(await screen.findByText("No pudimos cerrar la sesión. Intentá de nuevo.")).toBeInTheDocument();
    expect(replace).not.toHaveBeenCalled();
  });

  it("si la sesión ya expiró al cerrar (401) redirige igual", async () => {
    installFakeFetch({
      "GET /api/v1/auth/me": json(200, SYNTHETIC_ME),
      "GET /api/v1/auth/csrf": json(200, CSRF),
      "POST /api/v1/auth/logout": problem(401, "UNAUTHENTICATED"),
    });
    renderGate();

    await userEvent.setup().click(await screen.findByRole("button", { name: "Cerrar sesión" }));

    await waitFor(() => expect(replace).toHaveBeenCalledWith("/login"));
  });

  it("un admin de plataforma va a su área", async () => {
    installFakeFetch({
      "GET /api/v1/auth/me": json(200, { ...SYNTHETIC_ME, membershipId: null, role: "PLATFORM_ADMIN", tenant: null, mfaSetupRequired: false }),
    });
    renderGate();
    await waitFor(() => expect(replace).toHaveBeenCalledWith("/admin"));
    expect(screen.queryByText(/Contenido para/)).not.toBeInTheDocument();
  });
});
