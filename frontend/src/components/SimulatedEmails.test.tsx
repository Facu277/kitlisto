import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it } from "vitest";
import { CSRF, installFakeFetch, json } from "@/test/fake-fetch";
import { SimulatedEmailsPanel } from "./SimulatedEmails";

describe("SimulatedEmailsPanel", () => {
  it("lee el buzón solo cuando se pide y muestra el enlace de cada email", async () => {
    const { calls } = installFakeFetch({
      "GET /api/v1/auth/csrf": json(200, CSRF),
      "POST /api/v1/admin/simulated-emails/read?limit=50": json(200, [
        {
          recipient: "o***@e***.test",
          template: "ACCOUNT_INVITATION",
          subject: "Te invitaron a administrar una cuenta en KitListo",
          actionUrl: "/activar/token-ficticio",
          sentAt: "2026-12-15T13:00:00Z",
        },
      ]),
    });
    render(<SimulatedEmailsPanel />);
    expect(calls.some((c) => c.url.includes("simulated-emails"))).toBe(false);

    await userEvent.click(screen.getByRole("button", { name: "Mostrar los últimos emails" }));
    expect(await screen.findByText("Te invitaron a administrar una cuenta en KitListo")).toBeInTheDocument();
    expect(screen.getByText("o***@e***.test")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: /Abrir el enlace/ })).toHaveAttribute("href", "/activar/token-ficticio");
    expect(screen.getByText(/^15\/12, 10:00:00/)).toBeInTheDocument(); // hora de Argentina (UTC-3)
  });

  it("avisa cuando el buzón está vacío", async () => {
    installFakeFetch({
      "GET /api/v1/auth/csrf": json(200, CSRF),
      "POST /api/v1/admin/simulated-emails/read?limit=50": json(200, []),
    });
    render(<SimulatedEmailsPanel />);
    await userEvent.click(screen.getByRole("button", { name: "Mostrar los últimos emails" }));
    expect(await screen.findByText("Todavía no se envió ningún email.")).toBeInTheDocument();
  });
});
