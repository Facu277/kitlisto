"use client";

import { useState, type FormEvent } from "react";
import {
  PRODUCT_LIMITS,
  SKU_PATTERN,
  createProduct,
  parsePriceInput,
  priceToInput,
  updateProduct,
  type Product,
  type ProductInput,
} from "@/lib/catalog";
import { errorMessage } from "@/lib/errors";
import { CATEGORIES, CATEGORY_LABELS, type ItemCategory } from "@/lib/school-lists";

const INPUT = "w-full rounded-md border border-slate-300 px-3 py-2";

type Errors = Partial<Record<"sku" | "name" | "price" | "description" | "brand", string>>;

/**
 * Alta o edición de un producto (solo OWNER; el backend lo exige). En edición el SKU no se cambia y solo se envían
 * los campos modificados.
 */
export function ProductForm({
  product,
  onSaved,
  onCancel,
}: {
  product?: Product;
  onSaved: (product: Product) => void;
  onCancel: () => void;
}) {
  const editing = product !== undefined;
  const [sku, setSku] = useState(product?.sku ?? "");
  const [name, setName] = useState(product?.name ?? "");
  const [category, setCategory] = useState<ItemCategory>(product?.category ?? "OTROS");
  const [brand, setBrand] = useState(product?.brand ?? "");
  const [price, setPrice] = useState(product ? priceToInput(product.price) : "");
  const [description, setDescription] = useState(product?.description ?? "");
  const [errors, setErrors] = useState<Errors>({});
  const [submitError, setSubmitError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  function validate(): { input: ProductInput } | null {
    const next: Errors = {};
    const trimmedSku = sku.trim();
    const trimmedName = name.trim();
    const parsedPrice = parsePriceInput(price);
    if (!editing && (!trimmedSku || trimmedSku.length > PRODUCT_LIMITS.skuMax || !SKU_PATTERN.test(trimmedSku))) {
      next.sku = "Usá letras, números, punto, guion o guion bajo (hasta 64 caracteres, sin espacios).";
    }
    if (!trimmedName || trimmedName.length > PRODUCT_LIMITS.nameMax) {
      next.name = `Escribí un nombre de hasta ${PRODUCT_LIMITS.nameMax} caracteres.`;
    }
    if (parsedPrice === null) {
      next.price = "Ingresá un precio válido, por ejemplo 2500 o 2500,50.";
    }
    if (brand.trim().length > PRODUCT_LIMITS.brandMax) {
      next.brand = `La marca admite hasta ${PRODUCT_LIMITS.brandMax} caracteres.`;
    }
    if (description.length > PRODUCT_LIMITS.descriptionMax) {
      next.description = `La descripción admite hasta ${PRODUCT_LIMITS.descriptionMax} caracteres.`;
    }
    setErrors(next);
    if (Object.keys(next).length > 0 || parsedPrice === null) return null;
    return {
      input: {
        sku: trimmedSku,
        name: trimmedName,
        description: description.trim() || null,
        category,
        brand: brand.trim() || null,
        price: parsedPrice,
      },
    };
  }

  async function onSubmit(event: FormEvent) {
    event.preventDefault();
    const valid = validate();
    if (!valid) return;
    const { input } = valid;
    setBusy(true);
    setSubmitError(null);
    try {
      if (!editing) {
        onSaved(await createProduct(input));
        return;
      }
      const changes: Partial<Omit<ProductInput, "sku">> = {};
      if (input.name !== product.name) changes.name = input.name;
      if ((input.description ?? null) !== (product.description ?? null)) changes.description = input.description ?? "";
      if (input.category !== product.category) changes.category = input.category;
      if ((input.brand ?? null) !== (product.brand ?? null)) changes.brand = input.brand ?? "";
      if (input.price !== product.price) changes.price = input.price;
      onSaved(Object.keys(changes).length === 0 ? product : await updateProduct(product.id, changes));
    } catch (err) {
      setSubmitError(errorMessage(err, "No pudimos guardar el producto. Intentá de nuevo."));
      setBusy(false);
    }
  }

  function field(id: keyof Errors) {
    return errors[id] ? { "aria-invalid": true, "aria-describedby": `product-${id}-error` } : {};
  }

  function fieldError(id: keyof Errors) {
    return errors[id] ? (
      <span id={`product-${id}-error`} className="text-sm text-red-700">
        {errors[id]}
      </span>
    ) : null;
  }

  return (
    <form
      onSubmit={onSubmit}
      noValidate
      aria-label={editing ? `Editar ${product.name}` : "Nuevo producto"}
      className="space-y-3 rounded-lg border border-slate-200 bg-white p-4"
    >
      <h2 className="text-lg font-semibold">{editing ? `Editar ${product.name}` : "Nuevo producto"}</h2>
      <div className="grid gap-3 md:grid-cols-2">
        <div className="flex flex-col gap-1 text-sm">
          {editing ? (
            <>
              <span>SKU</span>
              <span className="font-mono text-slate-700">{product.sku}</span>
            </>
          ) : (
            <label className="flex flex-col gap-1">
              SKU
              <input value={sku} maxLength={PRODUCT_LIMITS.skuMax} onChange={(e) => setSku(e.target.value)} className={INPUT} {...field("sku")} />
            </label>
          )}
          {fieldError("sku")}
        </div>
        <div className="flex flex-col gap-1 text-sm">
          <label className="flex flex-col gap-1">
            Nombre
            <input value={name} maxLength={PRODUCT_LIMITS.nameMax} onChange={(e) => setName(e.target.value)} className={INPUT} {...field("name")} />
          </label>
          {fieldError("name")}
        </div>
        <label className="flex flex-col gap-1 text-sm">
          Categoría
          <select value={category} onChange={(e) => setCategory(e.target.value as ItemCategory)} className={INPUT}>
            {CATEGORIES.map((c) => (
              <option key={c} value={c}>
                {CATEGORY_LABELS[c]}
              </option>
            ))}
          </select>
        </label>
        <div className="flex flex-col gap-1 text-sm">
          <label className="flex flex-col gap-1">
            Marca (opcional)
            <input value={brand} maxLength={PRODUCT_LIMITS.brandMax} onChange={(e) => setBrand(e.target.value)} className={INPUT} {...field("brand")} />
          </label>
          {fieldError("brand")}
        </div>
        <div className="flex flex-col gap-1 text-sm">
          <label className="flex flex-col gap-1">
            Precio (ARS)
            <input inputMode="decimal" value={price} onChange={(e) => setPrice(e.target.value)} placeholder="2500,50" className={INPUT} {...field("price")} />
          </label>
          {fieldError("price")}
        </div>
      </div>
      <div className="flex flex-col gap-1 text-sm">
        <label className="flex flex-col gap-1">
          Descripción (opcional)
          <textarea
            value={description}
            maxLength={PRODUCT_LIMITS.descriptionMax}
            onChange={(e) => setDescription(e.target.value)}
            rows={2}
            className={INPUT}
            {...field("description")}
          />
        </label>
        {fieldError("description")}
      </div>
      {submitError && (
        <p role="alert" className="text-sm text-red-700">
          {submitError}
        </p>
      )}
      <div className="flex gap-3">
        <button type="submit" disabled={busy} className="rounded-md bg-sky-700 px-4 py-2 font-medium text-white hover:bg-sky-800 disabled:opacity-60">
          {editing ? "Guardar cambios" : "Crear producto"}
        </button>
        <button type="button" onClick={onCancel} className="rounded-md border border-slate-300 px-4 py-2 hover:bg-slate-100">
          Cancelar
        </button>
      </div>
    </form>
  );
}
