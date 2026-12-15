import { expect, test } from "@playwright/test";
import { USERS, login } from "./support";

test("sin sesión, el panel redirige al login; con sesión muestra la cuenta", async ({ page }) => {
  await page.goto("/");
  await expect(page).toHaveURL(/\/login/);
  await login(page, USERS.ownerNorte);
  await expect(page.getByText("Librería Ejemplo Norte").first()).toBeVisible();
});
