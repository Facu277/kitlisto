import Link from "next/link";

/** Marca: una bolsa de útiles con un tilde (la lista ya está armada). Decorativa: el nombre va como texto. */
export function KitMark({ className = "h-8 w-8" }: { className?: string }) {
  return (
    <svg viewBox="0 0 32 32" className={className} aria-hidden="true" focusable="false">
      <path d="M11 9.5a5 5 0 0 1 10 0" fill="none" stroke="currentColor" strokeWidth="2.4" strokeLinecap="round" />
      <rect x="5" y="9" width="22" height="19" rx="4" fill="currentColor" />
      <path
        d="m11 18.5 3.6 3.6L21.5 15"
        fill="none"
        stroke="var(--color-lapiz)"
        strokeWidth="2.8"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  );
}

/** Logo con enlace al inicio de cada área (portal, panel o administración). */
export function BrandLink({ href, area }: { href: string; area?: string }) {
  return (
    <Link href={href} className="flex shrink-0 items-center gap-2 text-tinta">
      <KitMark />
      <span className="flex flex-col leading-none">
        <span className="font-display text-xl font-bold tracking-tight text-grafito">KitListo</span>
        {area && <span className="mt-0.5 text-xs text-slate-600">{area}</span>}
      </span>
    </Link>
  );
}
