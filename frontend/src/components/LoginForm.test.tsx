import { render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { CSRF, SYNTHETIC_ME, installFakeFetch, json, problem } from "@/test/fake-fetch";
import { LoginForm } from "./LoginForm";

const replace = vi.fn();
// Router estable, como el de Next (un objeto nuevo por render relanzaría los efectos).
const router = { replace, push: vi.fn() };
vi.mock("next/navigation", () => ({ usePathname: () => "/", useRouter: () => router }));

const EMAIL = "propietario@libreria-norte.example.test";
const PASSWORD = "contrasena-sintetica";

async function fillAndSubmit() {
  const user = userEvent.setup();
  await user.type(screen.getByLabelText("Email"), EMAIL);
  await user.type(screen.getByLabelText("Contraseña"), PASSWORD);
  await user.click(screen.getByRole("button", { name: "Ingresar" }));
  return user;
}

describe("LoginForm", () => {
  beforeEach(() => {
    replace.mockReset();
  });

  it("inicia sesión y redirige al inicio", async () => {
    const { calls } = installFakeFetch({
      "GET /api/v1/auth/csrf": json(200, CSRF),
      "POST /api/v1/auth/login": json(200, SYNTHETIC_ME),
    });
    render(<LoginForm />);

    await fillAndSubmit();

    await waitFor(() => expect(replace).toHaveBeenCalledWith("/"));
    expect(JSON.parse(calls[1]?.init.body as string)).toEqual({ email: EMAIL, password: PASSWORD });
  });

  it("valida campos vacíos sin llamar a la API", async () => {
    const { calls } = installFakeFetch({});
    render(<LoginForm />);

    await userEvent.setup().click(screen.getByRole("button", { name: "Ingresar" }));

    expect(screen.getByRole("alert")).toHaveTextContent("Completá el email y la contraseña.");
    expect(calls).toHaveLength(0);
  });

  it.each([
    [401, "AUTH_INVALID_CREDENTIALS", "Email o contraseña incorrectos."],
    [429, "AUTH_RATE_LIMITED", "Demasiados intentos."],
    [503, "SERVICE_BUSY", "El servicio está ocupado."],
    [500, "INTERNAL_ERROR", "No pudimos iniciar sesión."],
    [403, "CSRF_INVALID", "El formulario expiró."],
  ])("con %i muestra un mensaje genérico y borra la contraseña", async (status, code, message) => {
    installFakeFetch({
      "GET /api/v1/auth/csrf": json(200, CSRF),
      "POST /api/v1/auth/login": problem(status, code),
    });
    render(<LoginForm />);

    await fillAndSubmit();

    await waitFor(() => expect(screen.getByRole("alert")).toHaveTextContent(message));
    expect(screen.getByRole("alert")).not.toHaveTextContent(EMAIL);
    expect(screen.getByLabelText("Contraseña")).toHaveValue("");
    expect(screen.getByLabelText("Email")).toHaveValue(EMAIL);
    expect(replace).not.toHaveBeenCalled();
  });

  it("un error de red muestra el mensaje genérico", async () => {
    vi.stubGlobal("fetch", vi.fn().mockRejectedValue(new TypeError("Failed to fetch")));
    render(<LoginForm />);

    await fillAndSubmit();

    await waitFor(() => expect(screen.getByRole("alert")).toHaveTextContent("No pudimos iniciar sesión."));
  });

  it("deshabilita el botón mientras envía (sin doble envío)", async () => {
    let release: (r: Response) => void = () => {};
    const { calls } = installFakeFetch({
      "GET /api/v1/auth/csrf": json(200, CSRF),
      "POST /api/v1/auth/login": () => new Promise<Response>((resolve) => (release = resolve)),
    });
    render(<LoginForm />);

    const user = await fillAndSubmit();
    const button = await screen.findByRole("button", { name: "Ingresando…" });
    expect(button).toBeDisabled();
    await user.click(button);

    release(json(200, SYNTHETIC_ME));
    await waitFor(() => expect(replace).toHaveBeenCalledWith("/"));
    expect(calls.filter((c) => c.method === "POST")).toHaveLength(1);
  });

  it("usa autocompletado de credenciales y campo de contraseña oculto", () => {
    render(<LoginForm />);
    expect(screen.getByLabelText("Email")).toHaveAttribute("autocomplete", "username");
    expect(screen.getByLabelText("Contraseña")).toHaveAttribute("type", "password");
    expect(screen.getByLabelText("Contraseña")).toHaveAttribute("autocomplete", "current-password");
  });

  it("pide el código del segundo factor a un admin y lo lleva a su área", async () => {
    let attempt = 0;
    const { calls } = installFakeFetch({
      "GET /api/v1/auth/csrf": json(200, CSRF),
      "POST /api/v1/auth/login": () =>
        attempt++ === 0
          ? problem(401, "AUTH_MFA_REQUIRED")
          : json(200, { ...SYNTHETIC_ME, membershipId: null, role: "PLATFORM_ADMIN", tenant: null, mfaSetupRequired: false }),
    });
    render(<LoginForm />);
    const user = await fillAndSubmit();

    const code = await screen.findByLabelText("Código de verificación");
    expect(screen.getByRole("alert")).toHaveTextContent("");
    await user.type(code, "12a3456");
    await user.click(screen.getByRole("button", { name: "Ingresar" }));

    await waitFor(() => expect(replace).toHaveBeenCalledWith("/admin"));
    expect(JSON.parse(calls.at(-1)?.init.body as string)).toEqual({ email: EMAIL, password: PASSWORD, totpCode: "123456" });
  });

  it("al llegar por una sesión vencida avisa por qué hay que volver a ingresar", () => {
    window.history.pushState({}, "", "/login?sesion=vencida");
    render(<LoginForm />);
    expect(screen.getByRole("status")).toHaveTextContent("Tu sesión venció por inactividad");
    window.history.pushState({}, "", "/login");
  });

  it("sin el aviso, no muestra el mensaje de sesión vencida", () => {
    render(<LoginForm />);
    expect(screen.queryByText(/sesión venció/)).not.toBeInTheDocument();
  });

  it("con la contraseña de demo, un botón por cuenta ingresa sin tipear y hay acceso de comprador", async () => {
    const { calls } = installFakeFetch({
      "GET /api/v1/auth/csrf": json(200, CSRF),
      "POST /api/v1/auth/login": json(200, SYNTHETIC_ME),
    });
    render(<LoginForm demoPassword="demo-sintetica-123" />);

    expect(screen.getAllByRole("button", { name: /^Ingresar como / })).toHaveLength(7);
    expect(screen.getByRole("link", { name: "Entrar como comprador y ver las ofertas" })).toHaveAttribute("href", "/kits");
    await userEvent.setup().click(screen.getByRole("button", { name: /Ingresar como Librería Norte · propietario/ }));

    await waitFor(() => expect(replace).toHaveBeenCalledWith("/"));
    expect(JSON.parse(calls[1]?.init.body as string)).toEqual({
      email: "owner.norte@example.test",
      password: "demo-sintetica-123",
    });
  });

  it("sin contraseña de demo no muestra los accesos rápidos", () => {
    render(<LoginForm demoPassword="" />);
    expect(screen.queryByText("Cuentas de demostración")).not.toBeInTheDocument();
  });
});
