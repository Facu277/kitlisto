import { CATEGORY_LABELS, type ListItem } from "@/lib/school-lists";

/** Artículos de una versión, en solo lectura. */
export function ItemsTable({ items, caption }: { items: ListItem[]; caption: string }) {
  if (items.length === 0) {
    return <p className="text-slate-600">Esta versión no tiene artículos.</p>;
  }
  return (
    <div className="overflow-x-auto rounded-lg border border-slate-200 bg-white">
      <table className="min-w-full text-left text-sm">
        <caption className="sr-only">{caption}</caption>
        <thead className="bg-slate-100 text-slate-700">
          <tr>
            <th scope="col" className="px-3 py-2 font-medium">
              #
            </th>
            <th scope="col" className="px-3 py-2 font-medium">
              Artículo
            </th>
            <th scope="col" className="px-3 py-2 font-medium">
              Categoría
            </th>
            <th scope="col" className="px-3 py-2 text-right font-medium">
              Cantidad
            </th>
            <th scope="col" className="px-3 py-2 font-medium">
              Tipo
            </th>
          </tr>
        </thead>
        <tbody>
          {items.map((item) => (
            <tr key={item.position} className="border-t border-slate-200 align-top">
              <td className="px-3 py-2 text-slate-500">{item.position}</td>
              <td className="px-3 py-2">
                <div className="font-medium">{item.description}</div>
                {item.notes && <div className="whitespace-pre-line text-slate-600">{item.notes}</div>}
              </td>
              <td className="px-3 py-2">{CATEGORY_LABELS[item.category] ?? item.category}</td>
              <td className="px-3 py-2 text-right">{item.quantity}</td>
              <td className="px-3 py-2">{item.mandatory ? "Obligatorio" : "Opcional"}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
