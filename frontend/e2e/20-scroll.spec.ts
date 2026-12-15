import { expect, test, type Page } from "@playwright/test";

// Corre después del recorrido (10-journey), que deja una escuela con ofertas en el portal.
test.use({ viewport: { width: 390, height: 640 }, isMobile: true, hasTouch: true });

/** Baja hasta el final; reintenta porque al hidratarse la página vuelve una vez al principio. */
async function scrollToBottom(page: Page) {
  await expect
    .poll(() =>
      page.evaluate(async () => {
        window.scrollTo(0, document.documentElement.scrollHeight);
        await new Promise((r) => setTimeout(r, 150));
        return window.scrollY;
      }),
    )
    .toBeGreaterThan(100);
}

const scrollY = (page: Page) => page.evaluate(() => window.scrollY);

test("al cambiar de pantalla la vista empieza desde arriba, también al volver atrás", async ({ page }) => {
  await page.goto("/kits");
  await scrollToBottom(page);

  await page.getByRole("link", { name: "Escuela Ejemplo Norte (ficticia)" }).click();
  await expect(page).toHaveURL(/\/kits\/institucion\//);
  await expect.poll(() => scrollY(page)).toBe(0);
  await expect(page.getByRole("navigation", { name: "Pasos para conseguir tu kit" })).toBeInViewport();

  await page.goBack();
  await expect(page).toHaveURL(/\/kits$/);
  await expect.poll(() => scrollY(page)).toBe(0);

  await scrollToBottom(page);
  await page.getByRole("link", { name: "Ingresar (librerías e instituciones)" }).click();
  await expect(page).toHaveURL(/\/login/);
  await expect.poll(() => scrollY(page)).toBe(0);
});
