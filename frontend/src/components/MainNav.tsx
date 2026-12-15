"use client";

import Link from "next/link";
import { usePathname } from "next/navigation";

/** Una sección está activa si es la ruta exacta o una subpágina (el inicio solo cuenta exacto). */
export function isActive(pathname: string, href: string, home: string): boolean {
  return href === home ? pathname === home : pathname === href || pathname.startsWith(`${href}/`);
}

/**
 * Navegación principal: la sección actual se marca con un subrayado en lápiz amarillo y aria-current.
 * En celular la fila se desplaza de costado en lugar de romperse en varias líneas.
 */
export function MainNav({
  links,
  home = "/",
  label = "Principal",
  dark = false,
}: {
  links: { href: string; label: string }[];
  home?: string;
  label?: string;
  /** Sobre fondo grafito (administración). */
  dark?: boolean;
}) {
  const pathname = usePathname() ?? home;
  return (
    <nav aria-label={label} className="-mx-4 overflow-x-auto px-4 sm:mx-0 sm:px-0">
      <ul className="flex gap-1 whitespace-nowrap text-[0.95rem]">
        {links.map((link) => {
          const active = isActive(pathname, link.href, home);
          return (
            <li key={link.href}>
              <Link
                href={link.href}
                aria-current={active ? "page" : undefined}
                className={`block rounded-md border-b-4 px-2.5 pb-1.5 pt-2 ${
                  active
                    ? `border-lapiz font-bold ${dark ? "text-white" : "text-grafito"}`
                    : dark
                      ? "border-transparent text-slate-200 hover:border-slate-500 hover:text-white"
                      : "border-transparent text-slate-700 hover:border-slate-300 hover:text-grafito"
                }`}
              >
                {link.label}
              </Link>
            </li>
          );
        })}
      </ul>
    </nav>
  );
}
