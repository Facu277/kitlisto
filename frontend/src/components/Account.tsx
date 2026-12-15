"use client";

import Link from "next/link";
import { useEffect, useState, type FormEvent } from "react";
import {
  MAX_PASSWORD,
  MIN_PASSWORD,
  acceptInvitation,
  changePassword,
  getInvitation,
  passwordProblem,
  type InvitationView,
} from "@/lib/account";
import { ApiError } from "@/lib/api";
import { errorMessage } from "@/lib/errors";
import { TIME_ZONE } from "@/lib/time";

const INPUT =
  "w-full rounded-md border border-slate-300 px-3 py-2 focus:border-sky-600 focus:outline-none focus:ring-2 focus:ring-sky-600/30";
const BUTTON =
  "w-full rounded-md bg-sky-700 px-4 py-2 font-medium text-white hover:bg-sky-800 disabled:cursor-not-allowed disabled:opacity-60";

function PasswordField({
  id,
  label,
  value,
  onChange,
  autoComplete,
}: {
  id: string;
  label: string;
  value: string;
  onChange: (value: string) => void;
  autoComplete: string;
}) {
  return (
    <div>
      <label htmlFor={id} className="mb-1 block text-sm font-medium">
        {label}
      </label>
      <input
        id={id}
        type="password"
        autoComplete={autoComplete}
        maxLength={MAX_PASSWORD}
        value={value}
        onChange={(e) => onChange(e.target.value)}
        className={INPUT}
      />
    </div>
  );
}

type ActivationState =
  | { kind: "loading" }
  | { kind: "ready"; invitation: InvitationView }
  | { kind: "invalid" }
  | { kind: "error" }
  | { kind: "done" };

/** Activación de la cuenta con el enlace de invitación (un solo uso, 72 horas). */
export function ActivateAccount({ token }: { token: string }) {
  const [state, setState] = useState<ActivationState>({ kind: "loading" });
  const [password, setPassword] = useState("");
  const [confirmation, setConfirmation] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    let active = true;
    getInvitation(token)
      .then((invitation) => active && setState({ kind: "ready", invitation }))
      .catch((err: unknown) => {
        if (!active) return;
        setState(err instanceof ApiError && err.status === 404 ? { kind: "invalid" } : { kind: "error" });
      });
    return () => {
      active = false;
    };
  }, [token]);

  async function onSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const problem = passwordProblem(password, confirmation);
    if (problem) {
      setError(problem);
      return;
    }
    setBusy(true);
    setError(null);
    try {
      await acceptInvitation(token, password);
      setState({ kind: "done" });
    } catch (err) {
      if (err instanceof ApiError && err.status === 404) {
        setState({ kind: "invalid" });
      } else {
        setError(errorMessage(err, "No pudimos activar la cuenta. Intentá de nuevo."));
      }
    } finally {
      setPassword("");
      setConfirmation("");
      setBusy(false);
    }
  }

  let body;
  if (state.kind === "loading") {
    body = <p role="status">Cargando…</p>;
  } else if (state.kind === "invalid") {
    body = (
      <p role="alert" className="text-slate-700">
        Este enlace no es válido: puede haber vencido, ya se usó o fue reemplazado por uno nuevo. Pedile a la
        administración de KitListo que te envíe otra invitación.
      </p>
    );
  } else if (state.kind === "error") {
    body = (
      <p role="alert" className="text-slate-700">
        No pudimos abrir la invitación. Recargá la página.
      </p>
    );
  } else if (state.kind === "done") {
    body = (
      <div role="status" className="space-y-3">
        <p>Tu cuenta quedó activada.</p>
        <Link href="/login" className="text-sky-800 underline">
          Ingresar a KitListo
        </Link>
      </div>
    );
  } else {
    const { invitation } = state;
    body = (
      <form onSubmit={onSubmit} noValidate className="space-y-4">
        <p className="text-sm text-slate-700">
          Hola, {invitation.displayName}. Definí tu contraseña para administrar <strong>{invitation.tenantName}</strong>{" "}
          en KitListo. El enlace vence el{" "}
          {new Date(invitation.expiresAt).toLocaleString("es-AR", { timeZone: TIME_ZONE })}.
        </p>
        <PasswordField
          id="new-password"
          label="Contraseña nueva"
          value={password}
          onChange={setPassword}
          autoComplete="new-password"
        />
        <PasswordField
          id="confirm-password"
          label="Repetí la contraseña"
          value={confirmation}
          onChange={setConfirmation}
          autoComplete="new-password"
        />
        <p className="text-xs text-slate-600">
          Entre {MIN_PASSWORD} y {MAX_PASSWORD} caracteres. Usá una que no uses en otros sitios.
        </p>
        <p role="alert" aria-live="assertive" className="min-h-5 text-sm text-red-700">
          {error}
        </p>
        <button type="submit" disabled={busy} className={BUTTON}>
          Activar cuenta
        </button>
      </form>
    );
  }

  return (
    <main className="flex min-h-screen items-center justify-center px-4">
      <div className="w-full max-w-md rounded-lg border border-slate-200 bg-white p-6 shadow-sm">
        <h1 className="mb-4 text-xl font-semibold">Activá tu cuenta</h1>
        {body}
      </div>
    </main>
  );
}

/** Cambio de contraseña de la sesión actual (cualquier tipo de cuenta). */
export function ChangePasswordForm() {
  const [current, setCurrent] = useState("");
  const [next, setNext] = useState("");
  const [confirmation, setConfirmation] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [done, setDone] = useState(false);
  const [busy, setBusy] = useState(false);
  const [expired, setExpired] = useState(false);

  async function onSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setDone(false);
    if (!current) {
      setError("Ingresá tu contraseña actual.");
      return;
    }
    const problem = passwordProblem(next, confirmation);
    if (problem) {
      setError(problem);
      return;
    }
    setBusy(true);
    setError(null);
    try {
      await changePassword(current, next);
      setDone(true);
    } catch (err) {
      if (err instanceof ApiError && err.status === 401) setExpired(true);
      else setError(errorMessage(err, "No pudimos cambiar la contraseña."));
    } finally {
      setCurrent("");
      setNext("");
      setConfirmation("");
      setBusy(false);
    }
  }

  return (
    <main className="flex min-h-screen items-center justify-center px-4">
      <div className="w-full max-w-md rounded-lg border border-slate-200 bg-white p-6 shadow-sm">
        <h1 className="mb-4 text-xl font-semibold">Cambiar contraseña</h1>
        {expired ? (
          <p role="alert">
            Tu sesión expiró.{" "}
            <Link href="/login" className="text-sky-800 underline">
              Volvé a ingresar
            </Link>
            .
          </p>
        ) : (
          <form onSubmit={onSubmit} noValidate className="space-y-4">
            <PasswordField
              id="current-password"
              label="Contraseña actual"
              value={current}
              onChange={setCurrent}
              autoComplete="current-password"
            />
            <PasswordField
              id="new-password"
              label="Contraseña nueva"
              value={next}
              onChange={setNext}
              autoComplete="new-password"
            />
            <PasswordField
              id="confirm-password"
              label="Repetí la contraseña nueva"
              value={confirmation}
              onChange={setConfirmation}
              autoComplete="new-password"
            />
            <p role="alert" aria-live="assertive" className="min-h-5 text-sm text-red-700">
              {error}
            </p>
            {done && (
              <p role="status" className="text-sm text-emerald-800">
                Listo: tu contraseña cambió.
              </p>
            )}
            <button type="submit" disabled={busy} className={BUTTON}>
              Guardar
            </button>
          </form>
        )}
        <p className="mt-6 text-sm">
          <Link href="/" className="text-sky-800 underline">
            Volver al inicio
          </Link>
        </p>
      </div>
    </main>
  );
}
