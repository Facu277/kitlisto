import { createHmac } from "node:crypto";
import { expect, type Page } from "@playwright/test";

export const PASSWORD = process.env.KITLISTO_E2E_PASSWORD ?? "";

export const USERS = {
  institution: "admin.escuela.norte@example.test",
  ownerNorte: "owner.norte@example.test",
  staffNorte: "staff.norte@example.test",
  ownerSur: "owner.sur@example.test",
  admin: "admin@example.test",
} as const;

/** Ingresa con un usuario sintético del seed y espera a salir de /login. */
export async function login(page: Page, email: string): Promise<void> {
  expect(PASSWORD, "falta KITLISTO_E2E_PASSWORD: correr con npm run e2e").not.toBe("");
  await page.goto("/login");
  await page.getByLabel("Email").fill(email);
  await page.getByLabel("Contraseña").fill(PASSWORD);
  await page.getByRole("button", { name: /ingresar/i }).click();
  await expect(page).not.toHaveURL(/\/login/);
}

/** TOTP (RFC 6238, SHA-1, 30 s, 6 dígitos) para el segundo factor del admin sintético. */
export function totp(base32Secret: string, at = Date.now()): string {
  const alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
  let bits = "";
  for (const c of base32Secret.replace(/[\s=]/g, "").toUpperCase()) {
    bits += alphabet.indexOf(c).toString(2).padStart(5, "0");
  }
  const bytes = Buffer.from((bits.match(/.{8}/g) ?? []).map((b) => parseInt(b, 2)));
  const counter = Buffer.alloc(8);
  counter.writeBigUInt64BE(BigInt(Math.floor(at / 1000 / 30)));
  const hash = createHmac("sha1", bytes).update(counter).digest();
  const offset = hash.readUInt8(hash.length - 1) & 0x0f;
  const code = (hash.readUInt32BE(offset) & 0x7fffffff) % 1_000_000;
  return code.toString().padStart(6, "0");
}
