import { render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { CSRF, SYNTHETIC_ME, installFakeFetch, json, noContent, problem } from "@/test/fake-fetch";
import { AdminGate, AuditViewer, TenantDetailPanel, TenantList } from "./Admin";

const replace = vi.fn();
const router = { replace, push: vi.fn() };
vi.mock("next/navigation", () => ({ usePathname: () => "/", useRouter: () => router }));

const ADMIN_ME = {
  userId: "00000000-0000-4000-8000-0000000000a1",
  email: "admin@example.test",
  displayName: "Administración Ejemplo",
  membershipId: null,
  role: "PLATFORM_ADMIN",
  tenant: null,
  mfaSetupRequired: false,
};

const TENANT = {
  id: "00000000-0000-4000-8000-0000000000b1",
  name: "Librería Ficticia Centro",
  slug: "libreria-ficticia-centro",
  kind: "BOOKSTORE",
  status: "VERIFIED",
  createdAt: "2026-12-01T12:00:00Z",
  verifiedAt: "2026-12-02T12:00:00Z",
  responsibleId: "00000000-0000-4000-8000-0000000000c1",
  responsibleName: "Responsable Ficticio",
  responsibleEmail: "responsable@example.test",
  responsibleStatus: "ACTIVE",
  invitation: "PENDING",
};

const MEMBER = {
  userId: "00000000-0000-4000-8000-0000000000c1",
  displayName: "Responsable Ficticio",
  email: "responsable@example.test",
  role: "BOOKSTORE_OWNER",
  status: "ACTIVE",
  invitation: "PENDING",
};

function page<T>(items: T[]) {
  return { items, page: 0, size: 20, totalElements: items.length, totalPages: 1 };
}

describe("AdminGate", () => {
  beforeEach(() => replace.mockReset());

  it("muestra el área a un admin con segundo factor", async () => {
    installFakeFetch({ "GET /api/v1/auth/me": json(200, ADMIN_ME) });
    render(
      <AdminGate>
        <p>Contenido de admin</p>
      </AdminGate>,
    );
    expect(await screen.findByText("Contenido de admin")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Auditoría" })).toHaveAttribute("href", "/admin/audit");
  });

  it("una cuenta de librería vuelve a su inicio", async () => {
    installFakeFetch({ "GET /api/v1/auth/me": json(200, SYNTHETIC_ME) });
    render(
      <AdminGate>
        <p>Contenido de admin</p>
      </AdminGate>,
    );
    await waitFor(() => expect(replace).toHaveBeenCalledWith("/"));
    expect(screen.queryByText("Contenido de admin")).not.toBeInTheDocument();
  });

  it("sin segundo factor solo muestra la configuración y al confirmar habilita el área", async () => {
    const { calls } = installFakeFetch({
      "GET /api/v1/auth/me": json(200, { ...ADMIN_ME, mfaSetupRequired: true }),
      "GET /api/v1/auth/csrf": json(200, CSRF),
      "POST /api/v1/auth/mfa/setup": json(200, {
        secret: "JBSWY3DPEHPK3PXPJBSWY3DPEHPK3PXP",
        otpauthUri: "otpauth://totp/x",
      }),
      "POST /api/v1/auth/mfa/confirm": json(200, ADMIN_ME),
    });
    render(
      <AdminGate>
        <p>Contenido de admin</p>
      </AdminGate>,
    );
    const user = userEvent.setup();
    await user.click(await screen.findByRole("button", { name: "Generar clave" }));
    expect(await screen.findByLabelText("Clave secreta")).toHaveTextContent("JBSW Y3DP EHPK 3PXP");
    expect(screen.queryByText("Contenido de admin")).not.toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Confirmar" }));
    expect(screen.getByRole("alert")).toHaveTextContent("6 dígitos");
    await user.type(screen.getByLabelText("2. Código de 6 dígitos"), "123456");
    await user.click(screen.getByRole("button", { name: "Confirmar" }));
    expect(await screen.findByText("Contenido de admin")).toBeInTheDocument();
    expect(JSON.parse(calls.at(-1)?.init.body as string)).toEqual({ code: "123456" });
  });
});

describe("TenantList", () => {
  it("lista con filtros y crea una cuenta con invitación", async () => {
    const { calls } = installFakeFetch({
      "GET /api/v1/admin/tenants?page=0&size=20": json(200, page([TENANT])),
      "GET /api/v1/admin/tenants?status=SUSPENDED&page=0&size=20": json(200, page([])),
      "GET /api/v1/auth/csrf": json(200, CSRF),
      "POST /api/v1/admin/tenants": json(201, { tenant: { ...TENANT, status: "PENDING" }, members: [MEMBER] }),
    });
    render(<TenantList />);
    const row = await screen.findByRole("row", { name: /Librería Ficticia Centro/ });
    expect(within(row).getByText("Verificada")).toBeInTheDocument();
    expect(within(row).getByText("Invitación pendiente")).toBeInTheDocument();

    const user = userEvent.setup();
    await user.selectOptions(screen.getByLabelText("Estado"), "SUSPENDED");
    expect(await screen.findByText("No hay cuentas con esos filtros.")).toBeInTheDocument();
    await user.selectOptions(screen.getByLabelText("Estado"), "");
    await screen.findByRole("row", { name: /Librería Ficticia Centro/ });

    await user.click(screen.getByRole("button", { name: "Nueva cuenta" }));
    await user.type(screen.getByLabelText("Nombre"), "Librería Nueva");
    await user.type(screen.getByLabelText("Identificador (URL)"), "Mal Slug");
    await user.type(screen.getByLabelText("Nombre del responsable"), "Responsable Ficticio");
    await user.type(screen.getByLabelText("Email del responsable"), "nuevo@example.test");
    await user.click(screen.getByRole("button", { name: "Crear y enviar invitación" }));
    expect(screen.getByText(/solo admite minúsculas/)).toBeInTheDocument();
    expect(calls.some((c) => c.method === "POST")).toBe(false);

    await user.clear(screen.getByLabelText("Identificador (URL)"));
    await user.type(screen.getByLabelText("Identificador (URL)"), "libreria-nueva");
    await user.click(screen.getByRole("button", { name: "Crear y enviar invitación" }));
    await waitFor(() => expect(calls.some((c) => c.method === "POST" && c.url === "/api/v1/admin/tenants")).toBe(true));
    const post = calls.find((c) => c.method === "POST" && c.url === "/api/v1/admin/tenants");
    expect(JSON.parse(post?.init.body as string)).toEqual({
      kind: "BOOKSTORE",
      name: "Librería Nueva",
      slug: "libreria-nueva",
      responsibleName: "Responsable Ficticio",
      responsibleEmail: "nuevo@example.test",
      verified: false,
    });
  });

  it("muestra el error de identificador repetido", async () => {
    installFakeFetch({
      "GET /api/v1/admin/tenants?page=0&size=20": json(200, page([])),
      "GET /api/v1/auth/csrf": json(200, CSRF),
      "POST /api/v1/admin/tenants": problem(409, "SLUG_TAKEN"),
    });
    render(<TenantList />);
    const user = userEvent.setup();
    await user.click(await screen.findByRole("button", { name: "Nueva cuenta" }));
    await user.type(screen.getByLabelText("Nombre"), "Librería Nueva");
    await user.type(screen.getByLabelText("Identificador (URL)"), "libreria-nueva");
    await user.type(screen.getByLabelText("Nombre del responsable"), "Responsable Ficticio");
    await user.type(screen.getByLabelText("Email del responsable"), "nuevo@example.test");
    await user.click(screen.getByRole("button", { name: "Crear y enviar invitación" }));
    expect(await screen.findByText(/Ya existe una cuenta con ese identificador/)).toBeInTheDocument();
  });
});

describe("TenantDetailPanel", () => {
  it("suspende con motivo obligatorio y nota exigida para «Otro»", async () => {
    let status = "VERIFIED";
    const { calls } = installFakeFetch({
      [`GET /api/v1/admin/tenants/${TENANT.id}`]: () => json(200, { tenant: { ...TENANT, status }, members: [MEMBER] }),
      "GET /api/v1/auth/csrf": json(200, CSRF),
      [`POST /api/v1/admin/tenants/${TENANT.id}/suspend`]: () => {
        status = "SUSPENDED";
        return json(200, { tenant: { ...TENANT, status }, members: [MEMBER] });
      },
    });
    render(<TenantDetailPanel id={TENANT.id} />);
    const user = userEvent.setup();
    await user.click(await screen.findByRole("button", { name: "Suspender" }));
    const form = screen.getByLabelText("Motivo").closest("form")!;
    await user.click(within(form).getByRole("button", { name: "Suspender" }));
    expect(within(form).getByRole("alert")).toHaveTextContent("Elegí un motivo.");
    await user.selectOptions(screen.getByLabelText("Motivo"), "OTRO");
    await user.click(within(form).getByRole("button", { name: "Suspender" }));
    expect(within(form).getByRole("alert")).toHaveTextContent("la nota es obligatoria");
    await user.type(screen.getByLabelText(/Nota/), "Revisión ficticia");
    await user.click(within(form).getByRole("button", { name: "Suspender" }));

    expect(await screen.findByRole("button", { name: "Reactivar" })).toBeInTheDocument();
    expect(screen.getByText(/no pueden ingresar/)).toBeInTheDocument();
    const post = calls.find((c) => c.method === "POST" && c.url.endsWith("/suspend"));
    expect(JSON.parse(post?.init.body as string)).toEqual({ reason: "OTRO", note: "Revisión ficticia" });
  });

  it("reenvía la invitación pendiente y desactiva un usuario", async () => {
    const { calls } = installFakeFetch({
      [`GET /api/v1/admin/tenants/${TENANT.id}`]: json(200, { tenant: TENANT, members: [MEMBER] }),
      "GET /api/v1/auth/csrf": json(200, CSRF),
      [`POST /api/v1/admin/tenants/${TENANT.id}/invitation`]: json(200, { tenant: TENANT, members: [MEMBER] }),
      [`POST /api/v1/admin/users/${MEMBER.userId}/disable`]: noContent(),
    });
    render(<TenantDetailPanel id={TENANT.id} />);
    const user = userEvent.setup();
    await user.click(await screen.findByRole("button", { name: "Reenviar invitación" }));
    expect(await screen.findByText(/La anterior ya no funciona/)).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Desactivar" }));
    await user.selectOptions(screen.getByLabelText("Motivo"), "SEGURIDAD");
    await user.click(screen.getByRole("button", { name: "Desactivar a Responsable Ficticio" }));
    expect(await screen.findByText("Usuario actualizado.")).toBeInTheDocument();
    const post = calls.find((c) => c.url.endsWith("/disable"));
    expect(JSON.parse(post?.init.body as string)).toEqual({ reason: "SEGURIDAD", note: null });
  });
});

describe("AuditViewer", () => {
  it("filtra por cuenta, acción y fechas y muestra los eventos de plataforma", async () => {
    const entry = {
      id: "00000000-0000-4000-8000-0000000000d1",
      createdAt: "2026-12-10T15:00:00Z",
      accountId: null,
      accountName: null,
      actorType: "GUEST",
      actorUserId: null,
      action: "AUTH_LOGIN_FAILED",
      entityType: "app_user",
      entityId: null,
      outcome: "FAILURE",
      requestId: null,
      metadata: { reason: "invalid_credentials", ip: "192.0.2.0/24" },
    };
    const { calls } = installFakeFetch({
      [`GET /api/v1/admin/audit?account=${TENANT.id}&page=0&size=50`]: json(200, page([])),
      [`GET /api/v1/admin/audit?account=${TENANT.id}&action=AUTH_LOGIN_FAILED&from=2026-12-01&to=2026-12-31&page=0&size=50`]:
        json(200, page([entry])),
    });
    render(<AuditViewer initialAccount={TENANT.id} />);
    expect(await screen.findByText("No hay eventos con esos filtros.")).toBeInTheDocument();
    const user = userEvent.setup();
    await user.type(screen.getByLabelText("Acción"), "auth_login_failed");
    await user.type(screen.getByLabelText("Desde"), "2026-12-01");
    await user.type(screen.getByLabelText("Hasta"), "2026-12-31");
    await user.click(screen.getByRole("button", { name: "Filtrar" }));
    const row = await screen.findByRole("row", { name: /AUTH_LOGIN_FAILED/ });
    expect(within(row).getByText("Plataforma")).toBeInTheDocument();
    expect(within(row).getByText("Fallo")).toBeInTheDocument();
    expect(within(row).getByText(/reason: invalid_credentials/)).toBeInTheDocument();
    expect(calls).toHaveLength(2);
  });
});
