import { render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { CSRF, installFakeFetch, json, noContent, problem } from "@/test/fake-fetch";
import { ActivateAccount, ChangePasswordForm } from "./Account";

vi.mock("next/navigation", () => ({ usePathname: () => "/", useRouter: () => ({ replace: vi.fn(), push: vi.fn() }) }));

const TOKEN = "A".repeat(43);
const INVITATION = {
  displayName: "Responsable Ficticio",
  tenantName: "Librería Ficticia",
  expiresAt: "2026-12-17T12:00:00Z",
};

describe("ActivateAccount", () => {
  it("define la contraseña con el enlace en una cabecera", async () => {
    const { calls } = installFakeFetch({
      "GET /api/v1/account/invitations/current": json(200, INVITATION),
      "GET /api/v1/auth/csrf": json(200, CSRF),
      "POST /api/v1/account/invitations/current/accept": noContent(),
    });
    render(<ActivateAccount token={TOKEN} />);
    expect(await screen.findByText(/Librería Ficticia/)).toBeInTheDocument();
    const user = userEvent.setup();
    await user.type(screen.getByLabelText("Contraseña nueva"), "corta");
    await user.type(screen.getByLabelText("Repetí la contraseña"), "corta");
    await user.click(screen.getByRole("button", { name: "Activar cuenta" }));
    expect(screen.getByRole("alert")).toHaveTextContent("entre 12 y 128");

    await user.clear(screen.getByLabelText("Contraseña nueva"));
    await user.clear(screen.getByLabelText("Repetí la contraseña"));
    await user.type(screen.getByLabelText("Contraseña nueva"), "Sintetica-Segura-123");
    await user.type(screen.getByLabelText("Repetí la contraseña"), "Sintetica-Segura-124");
    await user.click(screen.getByRole("button", { name: "Activar cuenta" }));
    expect(screen.getByRole("alert")).toHaveTextContent("no coinciden");

    await user.clear(screen.getByLabelText("Contraseña nueva"));
    await user.clear(screen.getByLabelText("Repetí la contraseña"));
    await user.type(screen.getByLabelText("Contraseña nueva"), "Sintetica-Segura-123");
    await user.type(screen.getByLabelText("Repetí la contraseña"), "Sintetica-Segura-123");
    await user.click(screen.getByRole("button", { name: "Activar cuenta" }));
    expect(await screen.findByText("Tu cuenta quedó activada.")).toBeInTheDocument();

    for (const call of calls.filter((c) => c.url.startsWith("/api/v1/account"))) {
      expect((call.init.headers as Record<string, string>)["X-Invitation-Token"]).toBe(TOKEN);
      expect(call.url).not.toContain(TOKEN);
    }
    expect(JSON.parse(calls.at(-1)?.init.body as string)).toEqual({ password: "Sintetica-Segura-123" });
  });

  it("un enlace vencido o usado muestra un aviso sin formulario", async () => {
    installFakeFetch({ "GET /api/v1/account/invitations/current": problem(404, "NOT_FOUND") });
    render(<ActivateAccount token={TOKEN} />);
    expect(await screen.findByText(/Este enlace no es válido/)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Activar cuenta" })).not.toBeInTheDocument();
  });
});

describe("ChangePasswordForm", () => {
  it("cambia la contraseña y muestra el error si la actual es incorrecta", async () => {
    let attempt = 0;
    const { calls } = installFakeFetch({
      "GET /api/v1/auth/csrf": json(200, CSRF),
      "POST /api/v1/account/password": () => (attempt++ === 0 ? problem(400, "PASSWORD_INVALID") : noContent()),
    });
    render(<ChangePasswordForm />);
    const user = userEvent.setup();
    async function submit(current: string) {
      await user.type(screen.getByLabelText("Contraseña actual"), current);
      await user.type(screen.getByLabelText("Contraseña nueva"), "Sintetica-Nueva-123");
      await user.type(screen.getByLabelText("Repetí la contraseña nueva"), "Sintetica-Nueva-123");
      await user.click(screen.getByRole("button", { name: "Guardar" }));
    }
    await submit("No-Es-La-Clave");
    expect(await screen.findByText(/la actual debe ser correcta/)).toBeInTheDocument();
    await submit("Sintetica-Actual-123");
    expect(await screen.findByText("Listo: tu contraseña cambió.")).toBeInTheDocument();
    await waitFor(() => expect(calls.filter((c) => c.method === "POST")).toHaveLength(2));
    expect(JSON.parse(calls.at(-1)?.init.body as string)).toEqual({
      currentPassword: "Sintetica-Actual-123",
      newPassword: "Sintetica-Nueva-123",
    });
  });
});
