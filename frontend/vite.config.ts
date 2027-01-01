import { defineConfig } from "vitest/config";
import react from "@vitejs/plugin-react";

export default defineConfig({
  plugins: [react()],
  server: {
    // Só aceita conexões desta máquina; o simulador não deve ficar exposto na rede.
    host: "127.0.0.1",
    // As variáveis permitem subir uma instância temporária de teste sem afetar a principal.
    port: Number(process.env.NIMBO_WEB_PORT ?? 5173),
    strictPort: true,
    proxy: {
      // O navegador fala só com o Vite, então a API não precisa de CORS.
      "/api": {
        target: process.env.NIMBO_API ?? "http://localhost:8080",
        changeOrigin: true,
        rewrite: (path) => path.replace(/^\/api/, ""),
      },
    },
  },
  preview: {
    host: "127.0.0.1",
  },
  test: {
    environment: "node",
    // Integração usa o PBKDF2 real do servidor, inclusive várias autorizações seguidas.
    testTimeout:
      process.env.npm_lifecycle_event === "test:integration" ? 30_000 : 5_000,
  },
});
