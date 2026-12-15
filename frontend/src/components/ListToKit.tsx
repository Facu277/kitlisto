import styles from "./ListToKit.module.css";

/** Útiles de la lista de ejemplo (ficticia) y el ícono que cae en la bolsa. */
const ITEMS = [
  { text: "Cuaderno 48 hojas", icon: "cuaderno" },
  { text: "Lápiz negro HB", icon: "lapiz" },
  { text: "Goma de borrar", icon: "goma" },
  { text: "Regla de 20 cm", icon: "regla" },
  { text: "Témperas x 6", icon: "temperas" },
] as const;

const ROW_Y = [92, 128, 164, 200, 236];

function Icon({ kind }: { kind: (typeof ITEMS)[number]["icon"] }) {
  switch (kind) {
    case "cuaderno":
      return (
        <g>
          <rect x="-11" y="-14" width="22" height="28" rx="2" fill="#233d91" />
          <rect x="-11" y="-14" width="5" height="28" rx="1" fill="#192a5e" />
          <rect x="-3" y="-7" width="11" height="5" rx="1" fill="#fff" />
        </g>
      );
    case "lapiz":
      return (
        <g transform="rotate(-35)">
          <rect x="-4" y="-16" width="8" height="24" fill="#f4b723" />
          <path d="M-4 8h8l-4 9z" fill="#e9c9a0" />
          <path d="M-1.4 14h2.8l-1.4 3z" fill="#1e2533" />
          <rect x="-4" y="-20" width="8" height="5" fill="#d85a60" />
        </g>
      );
    case "goma":
      return (
        <g transform="rotate(-12)">
          <rect x="-12" y="-7" width="24" height="14" rx="3" fill="#f0b4b6" />
          <rect x="-1" y="-7" width="13" height="14" rx="3" fill="#233d91" />
        </g>
      );
    case "regla":
      return (
        <g transform="rotate(20)">
          <rect x="-18" y="-5" width="36" height="10" rx="1.5" fill="#7fb89a" />
          <path d="M-14-5v4M-9-5v6M-4-5v4M1-5v6M6-5v4M11-5v6" stroke="#1c3b2c" strokeWidth="1.2" />
        </g>
      );
    case "temperas":
      return (
        <g>
          <rect x="-13" y="-6" width="8" height="14" rx="2" fill="#c8323a" />
          <rect x="-4" y="-6" width="8" height="14" rx="2" fill="#f4b723" />
          <rect x="5" y="-6" width="8" height="14" rx="2" fill="#3e5db5" />
          <rect x="-13" y="-10" width="26" height="5" rx="1.5" fill="#1e2533" />
        </g>
      );
  }
}

/**
 * Animación de bienvenida (una sola vez al cargar): los útiles de una lista se tildan y caen en la bolsa, que
 * termina con la etiqueta "Kit listo". Con "reducir movimiento" se muestra directamente el estado final.
 */
export function ListToKit({ className = "" }: { className?: string }) {
  return (
    <svg
      viewBox="0 0 480 300"
      role="img"
      aria-labelledby="list-to-kit-title"
      className={`${styles.scene} ${className}`}
      focusable="false"
    >
      <title id="list-to-kit-title">
        Una lista escolar con sus útiles tildados se convierte en un kit listo para retirar
      </title>
      <defs>
        <pattern id="ltk-grid" width="12" height="12" patternUnits="userSpaceOnUse">
          <path d="M12 0H0V12" fill="none" stroke="#d7e0f1" strokeWidth="1" />
        </pattern>
        <clipPath id="ltk-bag-clip">
          <rect x="336" y="150" width="116" height="118" rx="14" />
        </clipPath>
      </defs>

      {/* Hoja de cuaderno */}
      <g className={styles.sheet}>
        <rect x="18" y="26" width="262" height="252" rx="6" fill="#fff" stroke="#c3cad8" />
        <rect x="18" y="26" width="262" height="252" rx="6" fill="url(#ltk-grid)" />
        <path d="M50 26v252" stroke="#c8323a" strokeOpacity=".5" strokeWidth="1.5" />
        <text x="62" y="62" className={styles.title}>
          Lista de 3.º grado
        </text>
        {ITEMS.map((item, i) => (
          <g key={item.text} className={`${styles.row} ${styles[`i${i}`]}`}>
            <rect
              x="62"
              y={ROW_Y[i]! - 13}
              width="16"
              height="16"
              rx="3"
              fill="#fff"
              stroke="#646d80"
              strokeWidth="1.6"
            />
            <path
              className={styles.check}
              d={`M64.5 ${ROW_Y[i]! - 5} l4 4.5 l8 -11`}
              pathLength={1}
              fill="none"
              stroke="#2e6b4f"
              strokeWidth="3"
              strokeLinecap="round"
              strokeLinejoin="round"
            />
            <text x="88" y={ROW_Y[i]} className={styles.item}>
              {item.text}
            </text>
            <line
              className={styles.strike}
              x1="88"
              x2={88 + item.text.length * 7.6}
              y1={ROW_Y[i]! - 5}
              y2={ROW_Y[i]! - 5}
              pathLength={1}
              stroke="#4a5266"
              strokeWidth="1.4"
            />
          </g>
        ))}
      </g>

      {/* Útiles que viajan de la hoja a la bolsa */}
      {ITEMS.map((item, i) => (
        <g key={item.icon} transform={`translate(252 ${ROW_Y[i]! - 6})`}>
          <g className={`${styles.fly} ${styles[`i${i}`]}`}>
            <Icon kind={item.icon} />
          </g>
        </g>
      ))}

      {/* Bolsa del kit */}
      <g className={styles.bag}>
        <path d="M368 152a26 26 0 0 1 52 0" fill="none" stroke="#1d3277" strokeWidth="7" strokeLinecap="round" />
        <rect x="336" y="150" width="116" height="118" rx="14" fill="#233d91" />
        <g clipPath="url(#ltk-bag-clip)">
          <rect className={styles.level} x="336" y="150" width="116" height="118" fill="#192a5e" />
        </g>
        <path
          d="m372 212 14 14 28-30"
          className={styles.bagCheck}
          pathLength={1}
          fill="none"
          stroke="#f4b723"
          strokeWidth="8"
          strokeLinecap="round"
          strokeLinejoin="round"
        />
      </g>

      {/* Etiqueta colgante */}
      <g className={styles.tag}>
        <path d="M432 150c8 2 12 8 12 16" fill="none" stroke="#1e2533" strokeWidth="1.5" />
        <g transform="translate(444 166)">
          <rect x="-34" y="0" width="68" height="30" rx="5" fill="#f4b723" stroke="#1e2533" strokeWidth="1.5" />
          <circle cx="0" cy="6" r="2.5" fill="#1e2533" />
          <text x="0" y="23" textAnchor="middle" className={styles.tagText}>
            Kit listo
          </text>
        </g>
      </g>
    </svg>
  );
}
