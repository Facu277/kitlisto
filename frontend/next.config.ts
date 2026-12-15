import type { NextConfig } from "next";
import { resolveApiOrigin } from "./src/lib/api-origin";

// Proxy del mismo origen: el navegador solo habla con el frontend; /api/v1/** se reenvía al backend.
// Así las cookies de sesión (HttpOnly) y CSRF quedan en el host del frontend y no hace falta CORS.
const apiOrigin = resolveApiOrigin(process.env.KITLISTO_API_ORIGIN);

// Las pruebas E2E (scripts/e2e.mjs) compilan en una carpeta aparte para no pisar la compilación de desarrollo.
const distDir = process.env.KITLISTO_NEXT_DIST_DIR === ".next-e2e" ? ".next-e2e" : ".next";

const nextConfig: NextConfig = {
  distDir,
  poweredByHeader: false,
  reactStrictMode: true,
  async rewrites() {
    return [{ source: "/api/v1/:path*", destination: `${apiOrigin}/api/v1/:path*` }];
  },
  async headers() {
    // Cabeceras para las páginas y recursos del frontend. Las respuestas de /api las define el backend.
    // La CSP (con nonce por solicitud) la agrega src/proxy.ts.
    return [
      {
        source: "/((?!api/).*)",
        headers: [
          { key: "X-Content-Type-Options", value: "nosniff" },
          { key: "Referrer-Policy", value: "no-referrer" },
          { key: "X-Frame-Options", value: "DENY" },
          { key: "Permissions-Policy", value: "camera=(), microphone=(), geolocation=(), payment=()" },
        ],
      },
    ];
  },
};

export default nextConfig;
