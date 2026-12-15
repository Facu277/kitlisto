import { expect, test, type Page } from "@playwright/test";
import { PASSWORD, USERS, login, totp } from "./support";
import {
  BUYER_EMAIL,
  BUYER_NAME,
  MESSAGE_FROM_BOOKSTORE,
  MESSAGE_FROM_BUYER,
  NEW_OWNER_EMAIL,
  NEW_OWNER_PASSWORD,
} from "./sensitive.mjs";

// Recorrido completo sobre la interfaz real (casos críticos 1, 3, 5, 6, 8, 10 y 12 de 11_pruebas_aceptacion.md).
// Serie: cada paso usa lo que dejó el anterior en la base efímera.
test.describe.configure({ mode: "serial" });

const RUN = Date.now().toString(36).slice(-5);
const DIVISION = `E2E ${RUN}`;
const LIST_TITLE = `2.º grado · División ${DIVISION} · 2027`;
const OFFER_TITLE = `Kit E2E ${RUN} (ficticio)`;
let orderLink = "";
let orderCode = "";
let offerPortalPath = "";
let bookstoreOrderPath = "";

async function newContextPage(page: Page): Promise<Page> {
  const context = await page.context().browser()!.newContext({ baseURL: test.info().project.use.baseURL });
  return context.newPage();
}

test("la institución crea una lista, carga artículos y publica la versión", async ({ page }) => {
  await login(page, USERS.institution);
  await page.goto("/institution/lists");
  const create = page.getByRole("region", { name: "Nueva lista" });
  await create.getByLabel("Ciclo lectivo").selectOption("2027");
  await create.getByLabel("Sala o grado").selectOption({ label: "2.º grado (Primario)" });
  await create.getByLabel("División o turno (opcional)").fill(DIVISION);
  await create.getByRole("button", { name: "Crear lista" }).click();
  await expect(page.getByRole("heading", { level: 1, name: LIST_TITLE })).toBeVisible();

  const articles = [
    { category: "Cuadernos", text: "Cuaderno rayado E2E", quantity: "2" },
    { category: "Escritura", text: "Lápiz negro E2E", quantity: "1" },
  ];
  for (const [i, a] of articles.entries()) {
    await page.getByRole("button", { name: "Agregar artículo" }).click();
    const item = page.getByRole("listitem", { name: `Artículo ${i + 1}` });
    await item.getByLabel("Categoría").selectOption({ label: a.category });
    await item.getByLabel("Descripción").fill(a.text);
    await item.getByLabel("Cantidad").fill(a.quantity);
  }
  await page.getByRole("button", { name: "Guardar borrador" }).click();
  await expect(page.getByRole("button", { name: "Guardar borrador" })).toBeDisabled();
  page.once("dialog", (d) => d.accept());
  await page.getByRole("button", { name: "Publicar versión 1" }).click();
  await expect(page.getByText("Versión 1 publicada.")).toBeVisible();
});

test("la librería asigna productos de su catálogo y arma la oferta", async ({ page }) => {
  await login(page, USERS.ownerNorte);
  await page.goto("/school-lists");
  await page.getByRole("link", { name: LIST_TITLE }).click();
  const mapping = page.getByRole("region", { name: "Productos de tu catálogo" });
  const assign = [
    { item: 1, search: "Cuaderno A4", product: "Cuaderno A4 rayado 80 hojas" },
    { item: 2, search: "lápices", product: "Caja de lápices de colores x12" },
  ];
  for (const a of assign) {
    await mapping.getByRole("button", { name: `Asignar productos del artículo ${a.item}` }).click();
    const form = mapping.getByRole("form", { name: "Buscar en el catálogo" });
    await form.getByLabel("Categoría").selectOption({ label: "Todas" });
    await form.getByRole("searchbox", { name: "Buscar producto" }).fill(a.search);
    await form.getByRole("button", { name: "Buscar" }).click();
    await mapping.getByRole("button", { name: `Usar como principal ${a.product}` }).click();
    await mapping.getByRole("button", { name: "Guardar" }).click();
    await expect(mapping.getByRole("row", { name: new RegExp(`^${a.item} .*${a.product}`) })).toBeVisible();
  }
  await expect(mapping.getByText("2 de 2 artículos tienen producto.")).toBeVisible();

  const create = page.getByRole("region", { name: "Crear oferta" });
  await create.getByLabel("Título de la oferta").fill(OFFER_TITLE);
  await create.getByRole("button", { name: "Crear oferta" }).click();
  await expect(page).toHaveURL(/\/offers\/[0-9a-f-]{36}/);
  await expect(page.getByRole("heading", { level: 1 })).toContainText(OFFER_TITLE);
  await expect(page.getByText("Precio sugerido (suma del catálogo):")).toContainText("8.200,50");

  const data = page.getByRole("region", { name: "Datos de la oferta" });
  await data.getByLabel("Precio final del kit (ARS)").fill("8000");
  await data.getByLabel("Vigente hasta").fill("2027-03-31");
  await data.getByRole("checkbox", { name: /^Sucursal Centro \(ficticia\)/ }).check();
  await data.getByRole("checkbox", { name: "Pago total en el local" }).check();
  await data.getByLabel("Seña").selectOption("PERCENT");
  await data.getByLabel("Porcentaje de seña").fill("25");
  // La librería norte es Pro en el seed: puede ofrecer pago online.
  await data.getByRole("checkbox", { name: /^Pago online/ }).check();
  await data.getByRole("button", { name: "Guardar datos" }).click();
  await expect(page.getByRole("region", { name: "Para publicar" })).toContainText("La oferta está completa.");

  const state = page.getByRole("region", { name: "Estado: Borrador" });
  await state.getByLabel("Kits disponibles").fill("1");
  await state.getByRole("button", { name: "Guardar stock" }).click();
  await expect(state.getByLabel("Kits disponibles")).toHaveValue("1");
  await state.getByRole("button", { name: "Publicar" }).click();
  await expect(page.getByRole("region", { name: "Estado: Publicada" })).toBeVisible();
});

test("el comprador encuentra el kit en el portal y reserva con seña (pago simulado)", async ({ page }) => {
  await page.goto("/kits");
  await page.getByRole("link", { name: "Escuela Ejemplo Norte (ficticia)" }).click();
  await page.getByRole("link", { name: `Primario · ${LIST_TITLE}` }).click();
  await page.getByRole("link", { name: OFFER_TITLE }).click();
  await expect(page.getByText("Vende:")).toContainText("Librería Ejemplo Norte");
  await expect(page.getByText(/^Vigente hasta/)).toHaveText("Vigente hasta 31/03/2027.");
  // Lo principal es el contenido del kit; la reserva se abre a pedido.
  await expect(page.getByRole("region", { name: "Qué incluye el kit" })).toBeVisible();

  await page.getByRole("button", { name: "Reservar este kit" }).click();
  await page.getByRole("radio", { name: "Seña ahora y el resto en el local" }).check();
  await page.getByLabel("Nombre y apellido").fill(BUYER_NAME);
  await page.getByLabel("Email").fill(BUYER_EMAIL);
  await page.getByRole("checkbox", { name: "Acepto las condiciones de la reserva" }).check();
  await page.getByRole("button", { name: "Reservar" }).click();
  offerPortalPath = new URL(page.url()).pathname;
  const sent = page.getByRole("region", { name: /^Pedido KL-[0-9A-F]+ enviado$/ });
  orderCode = /KL-[0-9A-F]+/.exec((await sent.getByRole("heading").textContent()) ?? "")![0];
  await expect(sent).toContainText("pagá $ 2.000,00");
  orderLink = await sent.getByRole("textbox", { name: "Enlace privado del pedido" }).inputValue();
  expect(orderLink).toMatch(/\/kits\/pedido\/[A-Za-z0-9_-]{20,}$/);
  await sent.getByRole("link", { name: "Ver mi pedido y pagar" }).click();
  await expect(page).toHaveURL(/\/kits\/pedido\//);
  const status = page.getByText("Estado:");
  await expect(status).toContainText("Esperando el pago de la seña");

  const payment = page.getByRole("region", { name: "Pago simulado — no se mueve dinero real" });
  await payment.getByRole("button", { name: "Rechazar pago" }).click();
  await expect(page.getByRole("listitem").filter({ hasText: "Pago simulado de $ 2.000,00: Rechazado" })).toBeVisible();
  await expect(status).toContainText("Esperando el pago de la seña");
  await payment.getByRole("button", { name: "Aprobar pago" }).click();
  await expect(status).toContainText("Pendiente de confirmación");
  await expect(page.getByText(/pagado \$ 2\.000,00/)).toBeVisible();

  const messages = page.getByRole("region", { name: "Mensajes" });
  await messages.getByLabel("Escribir a la librería").fill(MESSAGE_FROM_BUYER);
  await messages.getByRole("button", { name: "Enviar" }).click();
  await expect(messages.getByText(MESSAGE_FROM_BUYER)).toBeVisible();

  // El único kit quedó reservado: la oferta sigue visible pero no admite otra reserva (caso 6).
  await page.goto(offerPortalPath);
  await expect(page.getByText("Sin stock por ahora: no se puede reservar.")).toBeVisible();
  await expect(page.getByRole("button", { name: "Reservar" })).toHaveCount(0);
});

test("la librería ve el pedido, lo confirma y responde el mensaje", async ({ page }) => {
  await login(page, USERS.ownerNorte);
  await page.goto("/orders");
  await page.getByRole("link", { name: orderCode }).click();
  await expect(page.getByText(MESSAGE_FROM_BUYER)).toBeVisible();
  bookstoreOrderPath = new URL(page.url()).pathname;
  await expect(page.getByText("Pago simulado de $ 2.000,00: Aprobado")).toBeVisible();

  page.on("dialog", (d) => d.accept());
  await page.getByRole("button", { name: "Confirmar pedido" }).click();
  await expect(page.getByText("Estado:")).toContainText("Confirmado");
  const messages = page.getByRole("region", { name: "Mensajes" });
  await messages.getByLabel("Escribir al comprador").fill(MESSAGE_FROM_BOOKSTORE);
  await messages.getByRole("button", { name: "Enviar" }).click();
  await expect(messages.getByText(MESSAGE_FROM_BOOKSTORE)).toBeVisible();

  // El comprador, con su enlace privado y sin cuenta, ve la confirmación y la respuesta (caso 12).
  const buyer = await newContextPage(page);
  await buyer.goto(orderLink);
  await expect(buyer.getByText("Estado:")).toContainText("Confirmado");
  await expect(buyer.getByText(MESSAGE_FROM_BOOKSTORE)).toBeVisible();
  await buyer.context().close();
});

test("otra librería no ve el pedido ajeno ni sus mensajes", async ({ page }) => {
  await login(page, USERS.ownerSur);
  await page.goto("/orders");
  await expect(page.getByRole("link", { name: orderCode })).toHaveCount(0);
  await page.goto(bookstoreOrderPath);
  await expect(page.getByText(MESSAGE_FROM_BUYER)).toHaveCount(0);
  await expect(page.getByText(BUYER_NAME)).toHaveCount(0);
  await expect(page.getByRole("alert").filter({ hasText: "No encontramos ese pedido." })).toBeVisible();
});

test("el admin entra con segundo factor, suspende la librería, cambia el plan y da de alta una cuenta", async ({
  page,
}) => {
  await page.goto("/login");
  await page.getByLabel("Email").fill(USERS.admin);
  await page.getByLabel("Contraseña").fill(PASSWORD);
  await page.getByRole("button", { name: "Ingresar" }).click();
  await expect(page.getByRole("heading", { name: "Configurá el segundo factor" })).toBeVisible();
  await page.getByRole("button", { name: "Generar clave" }).click();
  const secret = (await page.getByLabel("Clave secreta").textContent()) ?? "";
  await page.getByLabel("2. Código de 6 dígitos").fill(totp(secret));
  await page.getByRole("button", { name: /confirmar|activar/i }).click();
  await expect(page).toHaveURL(/\/admin/);
  await page.getByRole("link", { name: "Librería Ejemplo Norte" }).click();
  const account = page.getByRole("region", { name: "Librería Ejemplo Norte" });

  const portal = await newContextPage(page);
  const listEntry = () => portal.getByRole("listitem").filter({ hasText: LIST_TITLE });
  await portal.goto("/kits/institucion/escuela-ejemplo-norte");
  await expect(listEntry()).toContainText("1 oferta");

  async function withReason(button: string, submit: string) {
    await account.getByRole("button", { name: button }).click();
    const form = account.locator("form").filter({ has: page.getByLabel("Motivo") });
    await form.getByLabel("Motivo").selectOption({ label: "Pedido del titular" });
    await form.getByRole("button", { name: submit }).click();
  }

  await withReason("Suspender", "Suspender");
  await expect(account.getByText("Suspendida", { exact: true })).toBeVisible();
  await portal.reload();
  await expect(listEntry()).toContainText("Sin ofertas todavía");

  await withReason("Reactivar", "Reactivar");
  await expect(account.getByText("Verificada", { exact: true })).toBeVisible();
  await portal.reload();
  await expect(listEntry()).toContainText("1 oferta");

  // Plan simulado (6c): pasar a Básico avisa que se conservan las ofertas publicadas.
  await withReason("Pasar a Básico", "Cambiar al plan Básico");
  await expect(page.getByRole("status")).toContainText("Las ofertas ya publicadas siguen");
  await expect(account.getByText("Básico", { exact: true })).toBeVisible();
  await withReason("Pasar a Pro", "Cambiar al plan Pro");
  await expect(account.getByText("Pro", { exact: true })).toBeVisible();
  await portal.context().close();

  // Alta de una cuenta nueva: sin email real, la invitación se abre desde el buzón simulado (6e).
  await page.goto("/admin");
  await page.getByRole("button", { name: "Nueva cuenta" }).click();
  const create = page.getByRole("form", { name: "Nueva cuenta" });
  await create.getByLabel("Tipo").selectOption("BOOKSTORE");
  await create.getByLabel("Nombre", { exact: true }).fill(`Librería E2E ${RUN} (ficticia)`);
  await create.getByLabel("Identificador (URL)").fill(`libreria-e2e-${RUN}`);
  await create.getByLabel("Nombre del responsable").fill("Responsable E2E (ficticio)");
  await create.getByLabel("Email del responsable").fill(NEW_OWNER_EMAIL);
  await create.getByRole("button", { name: "Crear y enviar invitación" }).click();
  await expect(page.getByRole("row", { name: new RegExp(`Librería E2E ${RUN} .*Invitación pendiente`) })).toBeVisible();

  await page.getByRole("link", { name: "Emails simulados" }).click();
  await page.getByRole("button", { name: "Mostrar los últimos emails" }).click();
  const invitation = page
    .getByRole("link", { name: "Abrir el enlace de «Te invitaron a administrar una cuenta en KitListo»" })
    .first();
  const activationPath = (await invitation.getAttribute("href")) ?? "";
  expect(activationPath).toMatch(/^\/activar\/[A-Za-z0-9_-]{20,}$/);
  await expect(page.getByRole("table")).not.toContainText(NEW_OWNER_EMAIL);

  const invitee = await newContextPage(page);
  await invitee.goto(activationPath);
  await invitee.getByLabel("Contraseña nueva").fill(NEW_OWNER_PASSWORD);
  await invitee.getByLabel("Repetí la contraseña").fill(NEW_OWNER_PASSWORD);
  await invitee.getByRole("button", { name: "Activar cuenta" }).click();
  await expect(invitee.getByText("Tu cuenta quedó activada.")).toBeVisible();
  await invitee.goto("/login");
  await invitee.getByLabel("Email").fill(NEW_OWNER_EMAIL);
  await invitee.getByLabel("Contraseña").fill(NEW_OWNER_PASSWORD);
  await invitee.getByRole("button", { name: "Ingresar" }).click();
  await expect(invitee.getByText(`Librería E2E ${RUN} (ficticia)`).first()).toBeVisible();
  await invitee.context().close();
});
