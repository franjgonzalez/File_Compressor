/**
 * Página pública /d/{id}. Lee el id de la ruta y consulta el API; no necesita
 * el token de propietario (solo ver y descargar).
 */
(() => {
  const statusEl = document.getElementById("status");
  const errorEl = document.getElementById("error");
  const transferEl = document.getElementById("transfer");
  const filenameEl = document.getElementById("filename");
  const metaEl = document.getElementById("meta");
  const entryList = document.getElementById("entry-list");
  const downloadBtn = document.getElementById("download-btn");

  function formatBytes(bytes) {
    if (bytes < 1024) {
      return `${bytes} B`;
    }
    if (bytes < 1024 * 1024) {
      return `${(bytes / 1024).toFixed(1)} KB`;
    }
    return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
  }

  function formatWhen(iso) {
    return new Date(iso).toLocaleString("es-ES", {
      dateStyle: "short",
      timeStyle: "short",
    });
  }

  function remainingLabel(expiresAt) {
    const ms = Date.parse(expiresAt) - Date.now();
    if (Number.isNaN(ms) || ms <= 0) {
      return "caduca ahora";
    }
    const minutes = Math.floor(ms / 60000);
    if (minutes < 60) {
      return `queda${minutes === 1 ? "" : "n"} ${Math.max(1, minutes)} minuto${minutes === 1 ? "" : "s"}`;
    }
    const hours = Math.floor(minutes / 60);
    if (hours < 48) {
      return `queda${hours === 1 ? "" : "n"} ${hours} hora${hours === 1 ? "" : "s"}`;
    }
    const days = Math.floor(hours / 24);
    return `queda${days === 1 ? "" : "n"} ${days} día${days === 1 ? "" : "s"}`;
  }

  function transferId() {
    const match = window.location.pathname.match(/^\/d\/([^/]+)\/?$/);
    return match ? decodeURIComponent(match[1]) : "";
  }

  function showError(message) {
    statusEl.hidden = true;
    transferEl.hidden = true;
    errorEl.hidden = false;
    errorEl.textContent = message;
  }

  async function load() {
    const id = transferId();
    if (!id) {
      showError("Este enlace no es válido.");
      return;
    }

    try {
      const response = await fetch(`/api/files/${id}/entries`);
      const payload = await response.json().catch(() => ({}));
      if (response.status === 410) {
        showError("Este enlace ha caducado.");
        return;
      }
      if (response.status === 404) {
        showError("Este enlace no existe o fue borrado.");
        return;
      }
      if (!response.ok) {
        showError(payload.error || "No se pudo cargar el envío.");
        return;
      }

      document.title = `${payload.filename} · Descargar`;
      filenameEl.textContent = payload.filename;
      metaEl.textContent =
        `${formatBytes(payload.sizeBytes)} · caduca ${formatWhen(payload.expiresAt)} (${remainingLabel(payload.expiresAt)})`;

      entryList.replaceChildren();
      const entries = payload.entries || [];
      if (entries.length === 0) {
        const empty = document.createElement("li");
        empty.textContent = "Este ZIP no contiene ficheros.";
        entryList.append(empty);
      } else {
        entries.forEach((entry) => {
          const row = document.createElement("li");
          const name = document.createElement("span");
          name.className = "name";
          name.textContent = entry.name;
          const size = document.createElement("span");
          size.className = "size";
          size.textContent = formatBytes(entry.sizeBytes);
          row.append(name, size);
          entryList.append(row);
        });
      }

      downloadBtn.href = `/api/files/${id}`;
      downloadBtn.setAttribute("download", payload.filename);
      statusEl.hidden = true;
      errorEl.hidden = true;
      transferEl.hidden = false;
    } catch {
      showError("No se pudo cargar el envío. Comprueba la conexión e inténtalo de nuevo.");
    }
  }

  load();
})();
