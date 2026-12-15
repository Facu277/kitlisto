"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { useCallback, useEffect, useState, type FormEvent, type ReactNode } from "react";
import { KitMark } from "@/components/Brand";
import { MainNav } from "@/components/MainNav";
import { Pagination } from "@/components/Pagination";
import {
  INVITATION_LABELS,
  KIND_LABELS,
  REASON_LABELS,
  ROLE_LABELS,
  STATUS_LABELS,
  changeTenantStatus,
  confirmMfa,
  createTenant,
  getTenant,
  listTenants,
  resendInvitation,
  searchAudit,
  setUserEnabled,
  startMfaSetup,
  type AccountKind,
  type AccountStatus,
  type AdminMember,
  type AdminTenant,
  type AuditEntry,
  type AuditFilters,
  type MfaSetup,
  type StatusReason,
  type TenantAction,
  type TenantDetail,
} from "@/lib/admin";
import { ApiError } from "@/lib/api";
import type { PageResult } from "@/lib/catalog";
import { errorMessage } from "@/lib/errors";
import { PLAN_LABELS, changeTenantPlan, type Plan } from "@/lib/plans";
import { getMe, isPlatformAdmin, logout, type AdminMe } from "@/lib/session";
import { TIME_ZONE } from "@/lib/time";
import { useSessionExpiredRedirect } from "@/lib/use-session-expiry";

const INPUT =
  "w-full rounded-md border border-slate-300 px-3 py-2 focus:border-sky-600 focus:outline-none focus:ring-2 focus:ring-sky-600/30";
const BUTTON =
  "rounded-md bg-sky-700 px-4 py-2 text-sm font-medium text-white hover:bg-sky-800 disabled:cursor-not-allowed disabled:opacity-60";
const SECONDARY = "rounded-md border border-slate-300 px-3 py-1.5 text-sm hover:bg-slate-100 disabled:opacity-60";

function formatDateTime(iso: string | null): string {
  if (!iso) return "—";
  return new Date(iso).toLocaleString("es-AR", {
    timeZone: TIME_ZONE,
    day: "2-digit",
    month: "2-digit",
    year: "numeric",
    hour: "2-digit",
    minute: "2-digit",
  });
}

function StatusBadge({ status }: { status: AccountStatus }) {
  const color =
    status === "VERIFIED"
      ? "bg-emerald-100 text-emerald-900"
      : status === "SUSPENDED"
        ? "bg-red-100 text-red-900"
        : "bg-amber-100 text-amber-900";
  return <span className={`rounded px-2 py-0.5 text-xs font-medium ${color}`}>{STATUS_LABELS[status]}</span>;
}

// ------------------------------------------------------------------ sesión y segundo factor

type GateState = { kind: "loading" } | { kind: "ready"; me: AdminMe } | { kind: "error" };

const ADMIN_LINKS = [
  { href: "/admin", label: "Cuentas" },
  { href: "/admin/reports", label: "Denuncias" },
  { href: "/admin/commissions", label: "Comisiones" },
  { href: "/admin/emails", label: "Emails simulados" },
  { href: "/admin/audit", label: "Auditoría" },
  { href: "/account/password", label: "Contraseña" },
];

/**
 * Área de administración: exige una sesión de admin de plataforma. Si todavía no configuró el segundo factor muestra
 * solo ese paso (el backend no da acceso de admin hasta confirmarlo). Las demás cuentas vuelven a su inicio.
 */
export function AdminGate({ children }: { children: ReactNode }) {
  const router = useRouter();
  useSessionExpiredRedirect();
  const [state, setState] = useState<GateState>({ kind: "loading" });

  useEffect(() => {
    let active = true;
    getMe()
      .then((me) => {
        if (!active) return;
        if (isPlatformAdmin(me)) setState({ kind: "ready", me });
        else router.replace("/");
      })
      .catch((err: unknown) => {
        if (!active) return;
        if (err instanceof ApiError && err.status === 401) router.replace("/login");
        else setState({ kind: "error" });
      });
    return () => {
      active = false;
    };
  }, [router]);

  async function onLogout() {
    try {
      await logout();
    } finally {
      router.replace("/login");
    }
  }

  if (state.kind === "loading") {
    return (
      <p role="status" className="p-8 text-center text-slate-600">
        Cargando…
      </p>
    );
  }
  if (state.kind === "error") {
    return (
      <p role="alert" className="p-8 text-center text-slate-700">
        No pudimos cargar tu sesión. Recargá la página.
      </p>
    );
  }
  const { me } = state;
  return (
    <>
      <header className="bg-slate-900 text-white">
        <div className="mx-auto flex max-w-6xl flex-wrap items-center justify-between gap-x-6 gap-y-2 px-4 pt-3">
          <span className="flex items-center gap-2">
            <KitMark className="h-8 w-8 text-sky-300" />
            <span className="flex flex-col leading-none">
              <span className="font-display text-xl font-bold tracking-tight">KitListo</span>
              <span className="mt-0.5 text-xs text-slate-300">Administración de la plataforma</span>
            </span>
          </span>
          <div className="flex items-center gap-3 text-sm">
            <span className="hidden sm:inline">{me.displayName}</span>
            <button
              type="button"
              onClick={onLogout}
              className="rounded-md border border-white/40 px-3 py-1.5 font-medium hover:bg-white/10"
            >
              Cerrar sesión
            </button>
          </div>
        </div>
        <div className={`mx-auto max-w-6xl px-4 ${me.mfaSetupRequired ? "pb-3" : "mt-2"}`}>
          {!me.mfaSetupRequired && <MainNav links={ADMIN_LINKS} home="/admin" label="Administración" dark />}
        </div>
      </header>
      <main className="mx-auto max-w-6xl px-4 py-8">
        {me.mfaSetupRequired ? (
          <MfaSetupPanel onDone={(updated) => setState({ kind: "ready", me: updated })} />
        ) : (
          children
        )}
      </main>
    </>
  );
}

/** Primer ingreso del admin: carga a mano el secreto en la app autenticadora y confirma con un código. */
export function MfaSetupPanel({ onDone }: { onDone: (me: AdminMe) => void }) {
  const router = useRouter();
  const [setup, setSetup] = useState<MfaSetup | null>(null);
  const [code, setCode] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onStart() {
    setBusy(true);
    setError(null);
    try {
      setSetup(await startMfaSetup());
    } catch (err) {
      setError(errorMessage(err, "No pudimos generar la clave. Intentá de nuevo."));
    } finally {
      setBusy(false);
    }
  }

  async function onConfirm(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!/^\d{6}$/.test(code)) {
      setError("Ingresá los 6 dígitos que muestra la app.");
      return;
    }
    setBusy(true);
    setError(null);
    try {
      onDone(await confirmMfa(code));
    } catch (err) {
      setCode("");
      if (err instanceof ApiError && err.status === 401) {
        router.replace("/login"); // demasiados intentos: el backend cerró la sesión
        return;
      }
      setError(errorMessage(err, "No pudimos confirmar el código."));
    } finally {
      setBusy(false);
    }
  }

  return (
    <section aria-labelledby="mfa-title" className="mx-auto max-w-lg rounded-lg border border-slate-200 bg-white p-6">
      <h1 id="mfa-title" className="mb-2 text-xl font-semibold">
        Configurá el segundo factor
      </h1>
      <p className="mb-4 text-sm text-slate-700">
        Para administrar la plataforma necesitás un código de una app autenticadora (por ejemplo, la de tu teléfono)
        además de la contraseña.
      </p>
      {!setup ? (
        <button type="button" onClick={onStart} disabled={busy} className={BUTTON}>
          Generar clave
        </button>
      ) : (
        <form onSubmit={onConfirm} noValidate className="space-y-4">
          <div>
            <p className="mb-1 text-sm font-medium">1. Cargá esta clave a mano en la app (tipo: basada en tiempo)</p>
            <code
              className="block break-all rounded bg-slate-100 px-3 py-2 font-mono text-sm"
              aria-label="Clave secreta"
            >
              {setup.secret.replace(/(.{4})/g, "$1 ").trim()}
            </code>
            <p className="mt-1 text-xs text-slate-600">
              Se muestra una sola vez. No la compartas ni la guardes en este equipo.
            </p>
          </div>
          <div>
            <label htmlFor="mfa-code" className="mb-1 block text-sm font-medium">
              2. Código de 6 dígitos
            </label>
            <input
              id="mfa-code"
              inputMode="numeric"
              autoComplete="one-time-code"
              maxLength={6}
              value={code}
              onChange={(e) => setCode(e.target.value.replace(/\D/g, ""))}
              className={`${INPUT} tracking-widest`}
            />
          </div>
          <button type="submit" disabled={busy} className={BUTTON}>
            Confirmar
          </button>
        </form>
      )}
      <p role="alert" aria-live="assertive" className="mt-3 min-h-5 text-sm text-red-700">
        {error}
      </p>
    </section>
  );
}

// ------------------------------------------------------------------ cuentas

/** Lista de librerías e instituciones con filtros y el formulario de alta. */
export function TenantList() {
  const [kind, setKind] = useState<AccountKind | "">("");
  const [status, setStatus] = useState<AccountStatus | "">("");
  const [q, setQ] = useState("");
  const [search, setSearch] = useState("");
  const [page, setPage] = useState(0);
  const [data, setData] = useState<PageResult<AdminTenant> | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [showCreate, setShowCreate] = useState(false);

  const load = useCallback(() => {
    listTenants({ kind, status, q: search, page })
      .then((result) => {
        setError(null);
        setData(result);
      })
      .catch((err: unknown) => setError(errorMessage(err, "No pudimos cargar las cuentas.")));
  }, [kind, status, search, page]);

  useEffect(load, [load]);

  return (
    <section aria-labelledby="tenants-title">
      <div className="mb-4 flex flex-wrap items-center justify-between gap-3">
        <h1 id="tenants-title" className="text-xl font-semibold">
          Librerías e instituciones
        </h1>
        <button type="button" onClick={() => setShowCreate((v) => !v)} className={BUTTON}>
          {showCreate ? "Cerrar alta" : "Nueva cuenta"}
        </button>
      </div>
      {showCreate && (
        <CreateTenantForm
          onCreated={() => {
            setShowCreate(false);
            setPage(0);
            load();
          }}
        />
      )}
      <form
        role="search"
        onSubmit={(e) => {
          e.preventDefault();
          setPage(0);
          setSearch(q.trim());
        }}
        className="mb-4 flex flex-wrap items-end gap-3"
      >
        <div>
          <label htmlFor="filter-kind" className="mb-1 block text-xs font-medium">
            Tipo
          </label>
          <select
            id="filter-kind"
            value={kind}
            onChange={(e) => {
              setPage(0);
              setKind(e.target.value as AccountKind | "");
            }}
            className={INPUT}
          >
            <option value="">Todos</option>
            <option value="BOOKSTORE">Librerías</option>
            <option value="INSTITUTION">Instituciones</option>
          </select>
        </div>
        <div>
          <label htmlFor="filter-status" className="mb-1 block text-xs font-medium">
            Estado
          </label>
          <select
            id="filter-status"
            value={status}
            onChange={(e) => {
              setPage(0);
              setStatus(e.target.value as AccountStatus | "");
            }}
            className={INPUT}
          >
            <option value="">Todos</option>
            <option value="PENDING">Pendientes</option>
            <option value="VERIFIED">Verificadas</option>
            <option value="SUSPENDED">Suspendidas</option>
          </select>
        </div>
        <div className="grow">
          <label htmlFor="filter-q" className="mb-1 block text-xs font-medium">
            Nombre o identificador
          </label>
          <input id="filter-q" value={q} maxLength={80} onChange={(e) => setQ(e.target.value)} className={INPUT} />
        </div>
        <button type="submit" className={SECONDARY}>
          Buscar
        </button>
      </form>
      {error && (
        <p role="alert" className="mb-3 text-sm text-red-700">
          {error}
        </p>
      )}
      {!data ? (
        !error && <p role="status">Cargando…</p>
      ) : data.items.length === 0 ? (
        <p className="text-slate-600">No hay cuentas con esos filtros.</p>
      ) : (
        <div className="overflow-x-auto rounded-lg border border-slate-200 bg-white">
          <table className="w-full text-left text-sm">
            <thead className="bg-slate-50 text-xs uppercase text-slate-600">
              <tr>
                <th className="px-3 py-2">Cuenta</th>
                <th className="px-3 py-2">Tipo</th>
                <th className="px-3 py-2">Estado</th>
                <th className="px-3 py-2">Responsable</th>
                <th className="px-3 py-2">Alta</th>
              </tr>
            </thead>
            <tbody>
              {data.items.map((t) => (
                <tr key={t.id} className="border-t border-slate-100">
                  <td className="px-3 py-2">
                    <Link href={`/admin/tenants/${t.id}`} className="font-medium text-sky-800 underline">
                      {t.name}
                    </Link>
                    <div className="text-xs text-slate-500">{t.slug}</div>
                  </td>
                  <td className="px-3 py-2">{KIND_LABELS[t.kind]}</td>
                  <td className="px-3 py-2">
                    <StatusBadge status={t.status} />
                  </td>
                  <td className="px-3 py-2">
                    {t.responsibleName ?? "—"}
                    <div className="text-xs text-slate-500">{INVITATION_LABELS[t.invitation]}</div>
                  </td>
                  <td className="px-3 py-2">{formatDateTime(t.createdAt)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      {data && <Pagination page={data.page} totalPages={data.totalPages} onChange={setPage} />}
    </section>
  );
}

/** Alta de una cuenta con su responsable; el backend envía la invitación (email simulado). */
export function CreateTenantForm({ onCreated }: { onCreated: (detail: TenantDetail) => void }) {
  const [kind, setKind] = useState<AccountKind>("BOOKSTORE");
  const [name, setName] = useState("");
  const [slug, setSlug] = useState("");
  const [responsibleName, setResponsibleName] = useState("");
  const [responsibleEmail, setResponsibleEmail] = useState("");
  const [verified, setVerified] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!name.trim() || !responsibleName.trim() || !responsibleEmail.trim()) {
      setError("Completá el nombre, el responsable y su email.");
      return;
    }
    if (!/^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?$/.test(slug)) {
      setError("El identificador solo admite minúsculas, números y guiones (sin guion al principio ni al final).");
      return;
    }
    setBusy(true);
    setError(null);
    try {
      const detail = await createTenant({
        kind,
        name: name.trim(),
        slug,
        responsibleName: responsibleName.trim(),
        responsibleEmail: responsibleEmail.trim(),
        verified,
      });
      setNotice(`Cuenta creada. Enviamos la invitación a ${responsibleEmail.trim()} (vence en 72 horas).`);
      onCreated(detail);
    } catch (err) {
      setError(errorMessage(err, "No pudimos crear la cuenta."));
    } finally {
      setBusy(false);
    }
  }

  return (
    <form
      onSubmit={onSubmit}
      noValidate
      aria-labelledby="create-title"
      className="mb-6 grid gap-3 rounded-lg border border-slate-200 bg-white p-4 sm:grid-cols-2"
    >
      <h2 id="create-title" className="font-semibold sm:col-span-2">
        Nueva cuenta
      </h2>
      <div>
        <label htmlFor="new-kind" className="mb-1 block text-sm font-medium">
          Tipo
        </label>
        <select id="new-kind" value={kind} onChange={(e) => setKind(e.target.value as AccountKind)} className={INPUT}>
          <option value="BOOKSTORE">Librería</option>
          <option value="INSTITUTION">Institución</option>
        </select>
      </div>
      <div>
        <label htmlFor="new-name" className="mb-1 block text-sm font-medium">
          Nombre
        </label>
        <input id="new-name" value={name} maxLength={160} onChange={(e) => setName(e.target.value)} className={INPUT} />
      </div>
      <div>
        <label htmlFor="new-slug" className="mb-1 block text-sm font-medium">
          Identificador (URL)
        </label>
        <input
          id="new-slug"
          value={slug}
          maxLength={63}
          onChange={(e) => setSlug(e.target.value.toLowerCase())}
          className={INPUT}
        />
      </div>
      <div>
        <label htmlFor="new-responsible" className="mb-1 block text-sm font-medium">
          Nombre del responsable
        </label>
        <input
          id="new-responsible"
          value={responsibleName}
          maxLength={120}
          onChange={(e) => setResponsibleName(e.target.value)}
          className={INPUT}
        />
      </div>
      <div>
        <label htmlFor="new-email" className="mb-1 block text-sm font-medium">
          Email del responsable
        </label>
        <input
          id="new-email"
          type="email"
          value={responsibleEmail}
          maxLength={254}
          onChange={(e) => setResponsibleEmail(e.target.value)}
          className={INPUT}
        />
      </div>
      <label className="flex items-center gap-2 self-end text-sm">
        <input type="checkbox" checked={verified} onChange={(e) => setVerified(e.target.checked)} />
        Ya verificada (documentación revisada)
      </label>
      <div className="flex flex-wrap items-center gap-3 sm:col-span-2">
        <button type="submit" disabled={busy} className={BUTTON}>
          Crear y enviar invitación
        </button>
        <p role="alert" aria-live="assertive" className="text-sm text-red-700">
          {error}
        </p>
        <p role="status" className="text-sm text-emerald-800">
          {notice}
        </p>
      </div>
    </form>
  );
}

const ACTION_LABELS: Record<TenantAction, string> = {
  verify: "Verificar",
  suspend: "Suspender",
  reactivate: "Reactivar",
};

function actionsFor(status: AccountStatus): TenantAction[] {
  if (status === "PENDING") return ["verify", "suspend"];
  if (status === "VERIFIED") return ["suspend"];
  return ["reactivate"];
}

/** Motivo de una lista cerrada y nota opcional (obligatoria con "Otro"). */
function ReasonForm({
  label,
  busy,
  onSubmit,
  onCancel,
}: {
  label: string;
  busy: boolean;
  onSubmit: (reason: StatusReason, note: string) => void;
  onCancel: () => void;
}) {
  const [reason, setReason] = useState<StatusReason | "">("");
  const [note, setNote] = useState("");
  const [error, setError] = useState<string | null>(null);
  return (
    <form
      noValidate
      onSubmit={(e) => {
        e.preventDefault();
        if (!reason) return setError("Elegí un motivo.");
        if (reason === "OTRO" && !note.trim()) return setError("Con el motivo «Otro» la nota es obligatoria.");
        setError(null);
        onSubmit(reason, note);
      }}
      className="mt-3 space-y-3 rounded-md border border-slate-200 bg-slate-50 p-3"
    >
      <div>
        <label htmlFor="reason" className="mb-1 block text-sm font-medium">
          Motivo
        </label>
        <select
          id="reason"
          value={reason}
          onChange={(e) => setReason(e.target.value as StatusReason)}
          className={INPUT}
        >
          <option value="">Elegí un motivo</option>
          {(Object.keys(REASON_LABELS) as StatusReason[]).map((r) => (
            <option key={r} value={r}>
              {REASON_LABELS[r]}
            </option>
          ))}
        </select>
      </div>
      <div>
        <label htmlFor="note" className="mb-1 block text-sm font-medium">
          Nota (opcional, queda en la auditoría)
        </label>
        <textarea
          id="note"
          value={note}
          maxLength={300}
          rows={2}
          onChange={(e) => setNote(e.target.value)}
          className={INPUT}
        />
        <p className="mt-1 text-xs text-slate-600">No incluyas datos personales.</p>
      </div>
      <div className="flex items-center gap-3">
        <button type="submit" disabled={busy} className={BUTTON}>
          {label}
        </button>
        <button type="button" onClick={onCancel} className={SECONDARY}>
          Cancelar
        </button>
        <p role="alert" className="text-sm text-red-700">
          {error}
        </p>
      </div>
    </form>
  );
}

type Pending =
  | { kind: "tenant"; action: TenantAction }
  | { kind: "user"; member: AdminMember }
  | { kind: "plan"; plan: Plan }
  | null;

/** Detalle de una cuenta: estado, responsable, usuarios y acciones auditadas. */
export function TenantDetailPanel({ id }: { id: string }) {
  const [detail, setDetail] = useState<TenantDetail | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [pending, setPending] = useState<Pending>(null);
  const [busy, setBusy] = useState(false);

  const load = useCallback(() => {
    getTenant(id)
      .then(setDetail)
      .catch((err: unknown) => setError(errorMessage(err, "No pudimos cargar la cuenta.")));
  }, [id]);

  useEffect(load, [load]);

  async function run(work: () => Promise<unknown>, done: string) {
    setBusy(true);
    setError(null);
    setNotice(null);
    try {
      await work();
      setPending(null);
      setNotice(done);
      load();
    } catch (err) {
      setError(errorMessage(err, "No pudimos completar la acción."));
    } finally {
      setBusy(false);
    }
  }

  if (!detail) {
    return error ? (
      <p role="alert" className="text-red-700">
        {error}
      </p>
    ) : (
      <p role="status">Cargando…</p>
    );
  }
  const { tenant, members } = detail;
  return (
    <section aria-labelledby="tenant-title" className="space-y-6">
      <div>
        <Link href="/admin" className="text-sm text-sky-800 underline">
          ← Volver a las cuentas
        </Link>
        <h1 id="tenant-title" className="mt-2 text-xl font-semibold">
          {tenant.name}
        </h1>
        <p className="text-sm text-slate-600">
          {KIND_LABELS[tenant.kind]} · {tenant.slug} · alta {formatDateTime(tenant.createdAt)}
          {tenant.verifiedAt && ` · verificada ${formatDateTime(tenant.verifiedAt)}`}
        </p>
        <div className="mt-2 flex flex-wrap items-center gap-3">
          <StatusBadge status={tenant.status} />
          {actionsFor(tenant.status).map((action) => (
            <button
              key={action}
              type="button"
              disabled={busy}
              onClick={() => setPending({ kind: "tenant", action })}
              className={SECONDARY}
            >
              {ACTION_LABELS[action]}
            </button>
          ))}
          {tenant.invitation === "PENDING" || tenant.invitation === "EXPIRED" ? (
            <button
              type="button"
              disabled={busy}
              onClick={() =>
                run(() => resendInvitation(id), "Enviamos una invitación nueva. La anterior ya no funciona.")
              }
              className={SECONDARY}
            >
              Reenviar invitación
            </button>
          ) : null}
        </div>
        {tenant.kind === "BOOKSTORE" && (
          <div className="mt-3 flex flex-wrap items-center gap-3 text-sm">
            <span>
              Plan <strong>{PLAN_LABELS[tenant.plan]}</strong> (simulado, sin cobros)
            </span>
            <button
              type="button"
              disabled={busy}
              onClick={() => setPending({ kind: "plan", plan: tenant.plan === "PRO" ? "BASICO" : "PRO" })}
              className={SECONDARY}
            >
              {tenant.plan === "PRO" ? "Pasar a Básico" : "Pasar a Pro"}
            </button>
          </div>
        )}
        {pending?.kind === "plan" && (
          <ReasonForm
            label={`Cambiar al plan ${PLAN_LABELS[pending.plan]}`}
            busy={busy}
            onCancel={() => setPending(null)}
            onSubmit={(reason, note) =>
              run(
                () => changeTenantPlan(id, pending.plan, reason, note),
                pending.plan === "BASICO"
                  ? "Plan actualizado. Las ofertas ya publicadas siguen; no podrá publicar más de 5 ni cobrar online."
                  : "Plan actualizado.",
              )
            }
          />
        )}
        {tenant.status === "SUSPENDED" && (
          <p className="mt-2 text-sm text-slate-700">
            Sus usuarios no pueden ingresar y sus ofertas no aparecen en el portal. Los pedidos abiertos siguen visibles
            para los compradores con su enlace.
          </p>
        )}
        {pending?.kind === "tenant" && (
          <ReasonForm
            label={ACTION_LABELS[pending.action]}
            busy={busy}
            onCancel={() => setPending(null)}
            onSubmit={(reason, note) =>
              run(() => changeTenantStatus(id, pending.action, reason, note), "Estado actualizado.")
            }
          />
        )}
      </div>
      <p role="alert" aria-live="assertive" className="min-h-5 text-sm text-red-700">
        {error}
      </p>
      <p role="status" className="text-sm text-emerald-800">
        {notice}
      </p>
      <div>
        <h2 className="mb-2 font-semibold">Usuarios</h2>
        <div className="overflow-x-auto rounded-lg border border-slate-200 bg-white">
          <table className="w-full text-left text-sm">
            <thead className="bg-slate-50 text-xs uppercase text-slate-600">
              <tr>
                <th className="px-3 py-2">Nombre</th>
                <th className="px-3 py-2">Email</th>
                <th className="px-3 py-2">Rol</th>
                <th className="px-3 py-2">Estado</th>
                <th className="px-3 py-2">
                  <span className="sr-only">Acciones</span>
                </th>
              </tr>
            </thead>
            <tbody>
              {members.map((m) => (
                <tr key={m.userId} className="border-t border-slate-100">
                  <td className="px-3 py-2">{m.displayName}</td>
                  <td className="px-3 py-2">{m.email}</td>
                  <td className="px-3 py-2">{ROLE_LABELS[m.role] ?? m.role}</td>
                  <td className="px-3 py-2">
                    {m.status === "ACTIVE" ? "Activo" : "Desactivado"}
                    <div className="text-xs text-slate-500">{INVITATION_LABELS[m.invitation]}</div>
                  </td>
                  <td className="px-3 py-2 text-right">
                    <button
                      type="button"
                      disabled={busy}
                      onClick={() => setPending({ kind: "user", member: m })}
                      className={SECONDARY}
                    >
                      {m.status === "ACTIVE" ? "Desactivar" : "Reactivar"}
                    </button>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        {pending?.kind === "user" && (
          <ReasonForm
            label={
              pending.member.status === "ACTIVE"
                ? `Desactivar a ${pending.member.displayName}`
                : `Reactivar a ${pending.member.displayName}`
            }
            busy={busy}
            onCancel={() => setPending(null)}
            onSubmit={(reason, note) =>
              run(
                () => setUserEnabled(pending.member.userId, pending.member.status !== "ACTIVE", reason, note),
                "Usuario actualizado.",
              )
            }
          />
        )}
      </div>
      <p className="text-sm">
        <Link href={`/admin/audit?account=${tenant.id}`} className="text-sky-800 underline">
          Ver la auditoría de esta cuenta
        </Link>
      </p>
    </section>
  );
}

// ------------------------------------------------------------------ auditoría

const OUTCOME_LABELS: Record<string, string> = { SUCCESS: "Éxito", FAILURE: "Fallo", DENIED: "Denegado" };

function metadataText(metadata: Record<string, unknown>): string {
  return Object.entries(metadata)
    .map(([key, value]) => `${key}: ${Array.isArray(value) ? value.join(", ") : String(value)}`)
    .join(" · ");
}

/** Visor de la bitácora de toda la plataforma (la metadata ya viene seudonimizada desde el backend). */
export function AuditViewer({ initialAccount = "" }: { initialAccount?: string }) {
  const [draft, setDraft] = useState<AuditFilters>({ account: initialAccount });
  const [filters, setFilters] = useState<AuditFilters>({ account: initialAccount, page: 0 });
  const [data, setData] = useState<PageResult<AuditEntry> | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let active = true;
    searchAudit(filters)
      .then((page) => {
        if (!active) return;
        setError(null);
        setData(page);
      })
      .catch((err: unknown) => active && setError(errorMessage(err, "No pudimos cargar la auditoría.")));
    return () => {
      active = false;
    };
  }, [filters]);

  function field(name: keyof AuditFilters, label: string, type = "text") {
    return (
      <div>
        <label htmlFor={`audit-${name}`} className="mb-1 block text-xs font-medium">
          {label}
        </label>
        <input
          id={`audit-${name}`}
          type={type}
          value={(draft[name] as string | undefined) ?? ""}
          onChange={(e) => setDraft((d) => ({ ...d, [name]: e.target.value }))}
          className={INPUT}
        />
      </div>
    );
  }

  return (
    <section aria-labelledby="audit-title">
      <h1 id="audit-title" className="mb-4 text-xl font-semibold">
        Auditoría
      </h1>
      <form
        role="search"
        onSubmit={(e) => {
          e.preventDefault();
          setFilters({ ...draft, action: draft.action?.trim().toUpperCase(), page: 0 });
        }}
        className="mb-4 grid gap-3 sm:grid-cols-3 lg:grid-cols-6"
      >
        {field("account", "Cuenta (id)")}
        {field("action", "Acción")}
        <div>
          <label htmlFor="audit-outcome" className="mb-1 block text-xs font-medium">
            Resultado
          </label>
          <select
            id="audit-outcome"
            value={draft.outcome ?? ""}
            onChange={(e) => setDraft((d) => ({ ...d, outcome: e.target.value }))}
            className={INPUT}
          >
            <option value="">Todos</option>
            <option value="SUCCESS">Éxito</option>
            <option value="FAILURE">Fallo</option>
            <option value="DENIED">Denegado</option>
          </select>
        </div>
        {field("from", "Desde", "date")}
        {field("to", "Hasta", "date")}
        <div className="flex items-end">
          <button type="submit" className={SECONDARY}>
            Filtrar
          </button>
        </div>
      </form>
      {error && (
        <p role="alert" className="mb-3 text-sm text-red-700">
          {error}
        </p>
      )}
      {!data ? (
        !error && <p role="status">Cargando…</p>
      ) : data.items.length === 0 ? (
        <p className="text-slate-600">No hay eventos con esos filtros.</p>
      ) : (
        <div className="overflow-x-auto rounded-lg border border-slate-200 bg-white">
          <table className="w-full text-left text-sm">
            <thead className="bg-slate-50 text-xs uppercase text-slate-600">
              <tr>
                <th className="px-3 py-2">Fecha</th>
                <th className="px-3 py-2">Acción</th>
                <th className="px-3 py-2">Resultado</th>
                <th className="px-3 py-2">Cuenta</th>
                <th className="px-3 py-2">Actor</th>
                <th className="px-3 py-2">Detalle</th>
              </tr>
            </thead>
            <tbody>
              {data.items.map((e) => (
                <tr key={e.id} className="border-t border-slate-100 align-top">
                  <td className="whitespace-nowrap px-3 py-2">{formatDateTime(e.createdAt)}</td>
                  <td className="px-3 py-2 font-mono text-xs">{e.action}</td>
                  <td className="px-3 py-2">{OUTCOME_LABELS[e.outcome] ?? e.outcome}</td>
                  <td className="px-3 py-2">{e.accountName ?? "Plataforma"}</td>
                  <td className="px-3 py-2 text-xs">
                    {e.actorType}
                    {e.actorUserId && <div className="font-mono text-slate-500">{e.actorUserId.slice(0, 8)}</div>}
                  </td>
                  <td className="px-3 py-2 text-xs text-slate-700">{metadataText(e.metadata)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      {data && (
        <Pagination
          page={data.page}
          totalPages={data.totalPages}
          onChange={(page) => setFilters((f) => ({ ...f, page }))}
        />
      )}
    </section>
  );
}
