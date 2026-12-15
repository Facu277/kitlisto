import { render, screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import type { Me } from "@/lib/session";
import { SYNTHETIC_ME, institutionMe } from "@/test/fake-fetch";
import { RequireKind } from "./RequireKind";
import { navLinks } from "./SessionGate";

let current: Me = SYNTHETIC_ME as unknown as Me;
vi.mock("./SessionGate", async (importOriginal) => ({
  ...(await importOriginal<typeof import("./SessionGate")>()),
  useSession: () => current,
}));
vi.mock("next/navigation", () => ({ usePathname: () => "/", useRouter: () => ({ replace: vi.fn(), push: vi.fn() }) }));

describe("navegación según el tipo de cuenta", () => {
  it("una librería ve catálogo, sucursales y listas publicadas; una institución, su estructura y sus listas", () => {
    expect(navLinks(SYNTHETIC_ME as unknown as Me).map((l) => l.href)).toEqual([
      "/",
      "/catalog",
      "/stores",
      "/school-lists",
      "/offers",
      "/orders",
      "/inquiries",
      "/plan",
    ]);
    // El plan solo lo ve el propietario; el personal no.
    expect(navLinks({ ...SYNTHETIC_ME, role: "BOOKSTORE_STAFF" } as unknown as Me).map((l) => l.href)).not.toContain(
      "/plan",
    );
    expect(navLinks(institutionMe() as Me).map((l) => l.href)).toEqual([
      "/",
      "/institution/structure",
      "/institution/lists",
    ]);
  });

  it("RequireKind muestra el contenido solo al tipo de cuenta que corresponde", () => {
    current = institutionMe() as Me;
    const { rerender } = render(
      <RequireKind kind="BOOKSTORE">
        <p>Contenido de librería</p>
      </RequireKind>,
    );
    expect(screen.queryByText("Contenido de librería")).not.toBeInTheDocument();
    expect(screen.getByRole("alert")).toHaveTextContent("no está disponible para tu cuenta");

    current = SYNTHETIC_ME as unknown as Me;
    rerender(
      <RequireKind kind="BOOKSTORE">
        <p>Contenido de librería</p>
      </RequireKind>,
    );
    expect(screen.getByText("Contenido de librería")).toBeInTheDocument();
  });
});
