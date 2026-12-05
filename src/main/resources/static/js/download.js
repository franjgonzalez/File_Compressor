/**
 * Página pública /d/{id}.
 * Sin contraseña: entra solo. Con contraseña: solo pide la contraseña.
 * El correo solo se pide en modo email si no hay token personal (?t=).
 */
(() => {
  const statusEl = document.getElementById("status");
  const errorEl = document.getElementById("error");
  const gateEl = document.getElementById("gate");
  const gateMeta = document.getElementById("gate-meta");
  const gateError = document.getElementById("gate-error");
  const emailField = document.getElementById("email-field");
  const passwordField = document.getElementById("password-field");
  const accessEmail = document.getElementById("access-email");
  const accessPassword = document.getElementById("access-password");
  const transferEl = document.getElementById("transfer");
  const filenameEl = document.getElementById("filename");
  const metaEl = document.getElementById("meta");
  const entryList = document.getElementById("entry-list");
  const downloadBtn = document.getElementById("download-btn");

  let transferIdValue = "";
  let recipientToken = "";
  let downloadsRemaining = 0;
  let shareInfo = null;

  function storageKey() {
    return `fc.recipient.${transferIdValue}`;
  }

  function formatBytes(bytes) {
    if (bytes < 1024) return `${bytes} B`;
    if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
    return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
  }

  function formatWhen(iso) {
    return new Date(iso).toLocaleString("es-ES", { dateStyle: "short", timeStyle: "short" });
  }

  function remainingLabel(expiresAt) {
    const ms = Date.parse(expiresAt) - Date.now();
    if (Number.isNaN(ms) || ms <= 0) return "caduca ahora";
    const minutes = Math.floor(ms / 60000);
    if (minutes < 60) return `queda${minutes === 1 ? "" : "n"} ${Math.max(1, minutes)} minuto${minutes === 1 ? "" : "s"}`;
    const hours = Math.floor(minutes / 60);
    if (hours < 48) return `queda${hours === 1 ? "" : "n"} ${hours} hora${hours === 1 ? "" : "s"}`;
    const days = Math.floor(hours / 24);
    return `queda${days === 1 ? "" : "n"} ${days} día${days === 1 ? "" : "s"}`;
  }

  function transferId() {
    const match = window.location.pathname.match(/\/d\/([^/]+)\/?$/);
    return match ? decodeURIComponent(match[1]) : "";
  }

  function tokenFromQuery() {
    return new URLSearchParams(window.location.search).get("t") || "";
  }

  function showFatal(message) {
    statusEl.hidden = true;
    gateEl.hidden = true;
    transferEl.hidden = true;
    errorEl.hidden = false;
    errorEl.textContent = message;
  }

  function setGateError(message) {
    if (!message) {
      gateError.hidden = true;
      gateError.textContent = "";
      return;
    }
    gateError.hidden = false;
    gateError.textContent = message;
  }

  async function unlock(body) {
    const response = await fetch(`/file-compressor/api/files/${transferIdValue}/access`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(body),
    });
    const payload = await response.json().catch(() => ({}));
    if (!response.ok) throw new Error(payload.error || "No se pudo desbloquear el envío.");
    recipientToken = payload.recipientToken;
    downloadsRemaining = payload.downloadsRemaining;
    localStorage.setItem(storageKey(), recipientToken);
  }

  async function loadContents() {
    const response = await fetch(`/file-compressor/api/files/${transferIdValue}/entries`, {
      headers: { "X-Recipient-Token": recipientToken },
    });
    const payload = await response.json().catch(() => ({}));
    if (!response.ok) throw new Error(payload.error || "No se pudo cargar el contenido.");

    document.title = `${payload.filename} · Descargar`;
    filenameEl.textContent = payload.filename;
    metaEl.textContent =
      `${formatBytes(payload.sizeBytes)} · caduca ${formatWhen(payload.expiresAt)} (${remainingLabel(payload.expiresAt)})`
      + ` · te quedan ${downloadsRemaining} descarga${downloadsRemaining === 1 ? "" : "s"}`;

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

    statusEl.hidden = true;
    gateEl.hidden = true;
    errorEl.hidden = true;
    transferEl.hidden = false;
  }

  function needsEmailField() {
    // Solo modo email y sin enlace personal: hay que indicar el correo invitado.
    return shareInfo.shareMode === "email" && !tokenFromQuery();
  }

  function showGate() {
    statusEl.hidden = true;
    transferEl.hidden = true;
    errorEl.hidden = true;
    gateEl.hidden = false;
    gateMeta.textContent =
      `${shareInfo.filename} · ${formatBytes(shareInfo.sizeBytes)} · caduca ${formatWhen(shareInfo.expiresAt)}`
      + ` · hasta ${shareInfo.maxDownloadsPerPerson} descarga${shareInfo.maxDownloadsPerPerson === 1 ? "" : "s"} por persona`;

    const askEmail = needsEmailField();
    const askPassword = shareInfo.passwordRequired;
    emailField.hidden = !askEmail;
    accessEmail.required = askEmail;
    passwordField.hidden = !askPassword;
    accessPassword.required = askPassword;
  }

  function accessBody(extraPassword) {
    return {
      password: extraPassword || null,
      recipientToken: tokenFromQuery() || localStorage.getItem(storageKey()) || null,
      email: needsEmailField() ? (accessEmail.value.trim() || null) : null,
    };
  }

  async function enterTransfer(password) {
    await unlock(accessBody(password));
    await loadContents();
  }

  gateEl.addEventListener("submit", async (event) => {
    event.preventDefault();
    setGateError("");
    try {
      await enterTransfer(accessPassword.value || null);
    } catch (error) {
      setGateError(error.message);
    }
  });

  downloadBtn.addEventListener("click", async () => {
    try {
      const response = await fetch(`/file-compressor/api/files/${transferIdValue}`, {
        headers: { "X-Recipient-Token": recipientToken },
      });
      if (!response.ok) {
        const payload = await response.json().catch(() => ({}));
        throw new Error(payload.error || "No se pudo descargar.");
      }
      const blob = await response.blob();
      const url = URL.createObjectURL(blob);
      const a = document.createElement("a");
      a.href = url;
      a.download = shareInfo.filename;
      a.click();
      URL.revokeObjectURL(url);
      downloadsRemaining = Math.max(0, downloadsRemaining - 1);
      metaEl.textContent = metaEl.textContent.replace(
        /te quedan \d+ descarga[s]?/,
        `te quedan ${downloadsRemaining} descarga${downloadsRemaining === 1 ? "" : "s"}`
      );
    } catch (error) {
      showFatal(error.message);
    }
  });

  async function boot() {
    transferIdValue = transferId();
    if (!transferIdValue) {
      showFatal("Este enlace no es válido.");
      return;
    }

    try {
      const response = await fetch(`/file-compressor/api/files/${transferIdValue}/share-info`);
      const payload = await response.json().catch(() => ({}));
      if (response.status === 410) {
        showFatal("Este enlace ha caducado.");
        return;
      }
      if (response.status === 404) {
        showFatal("Este enlace no existe o fue borrado.");
        return;
      }
      if (!response.ok) {
        showFatal(payload.error || "No se pudo cargar el envío.");
        return;
      }
      shareInfo = payload;

      // Sin contraseña y sin necesidad de correo → entrar directamente.
      if (!shareInfo.passwordRequired && !needsEmailField()) {
        try {
          await enterTransfer(null);
          return;
        } catch (error) {
          const msg = error.message || "";
          // Límite agotado u otro error definitivo: no crear un destinatario nuevo.
          if (msg.includes("agotado") || msg.includes("caduc")) {
            showFatal(msg);
            return;
          }
          // Token guardado inválido: borrar y reintentar una vez como visitante nuevo.
          localStorage.removeItem(storageKey());
          try {
            await enterTransfer(null);
            return;
          } catch (retryError) {
            showFatal(retryError.message);
            return;
          }
        }
      }

      showGate();
    } catch {
      showFatal("No se pudo cargar el envío. Comprueba la conexión e inténtalo de nuevo.");
    }
  }

  boot();
})();
