/**
 * Ruta de Cloudflare: franjgonzalez.dev/file-compressor*
 * Reenvía el prefijo entero a Render. Spring lo recorta (PublicPrefixForwardFilter).
 * No seguir redirecciones: un 302 debe volver al navegador.
 */
export default {
  async fetch(request) {
    const incoming = new URL(request.url);
    const target = "https://file-compressor-nx59.onrender.com" + incoming.pathname + incoming.search;
    const headers = new Headers(request.headers);
    headers.set("Host", "file-compressor-nx59.onrender.com");
    headers.set("X-Forwarded-Host", incoming.host);
    headers.set("X-Forwarded-Proto", "https");
    return fetch(target, {
      method: request.method,
      headers,
      body: request.method === "GET" || request.method === "HEAD" ? undefined : request.body,
      redirect: "manual",
    });
  },
};
