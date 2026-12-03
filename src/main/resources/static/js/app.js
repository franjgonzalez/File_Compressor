/**
 * Cliente del remitente. "Mis envíos" en localStorage (id + ownerToken).
 * El propietario usa X-Owner-Token para ver, descargar y borrar.
 */
(() => {
  const MAX_FILE = 10 * 1024 * 1024;
  const MAX_TOTAL = 50 * 1024 * 1024;
  const DEFAULT_ZIP_NAME = "archivo.zip";
  const MIN_TTL_MS = 5 * 60 * 1000;
  const MAX_TTL_MS = 7 * 24 * 60 * 60 * 1000;
  const CUSTOM_MIN_MARGIN_MS = 60 * 1000;
  const STORAGE_KEY = "file-compressor.transfers";

  const picker = document.getElementById("picker");
  const drop = document.getElementById("drop");
  const list = document.getElementById("file-list");
  const listMeta = document.getElementById("list-meta");
  const empty = document.getElementById("empty");
  const errorBox = document.getElementById("error");
  const compressBtn = document.getElementById("compress-btn");
  const clearBtn = document.getElementById("clear-btn");
  const job = document.getElementById("job");
  const zipName = document.getElementById("zip-name");
  const expiry = document.getElementById("expiry");
  const expiryCustomField = document.getElementById("expiry-custom-field");
  const expiryCustom = document.getElementById("expiry-custom");
  const emailsField = document.getElementById("emails-field");
  const emailsInput = document.getElementById("emails");
  const passwordInput = document.getElementById("password");
  const maxDownloadsInput = document.getElementById("max-downloads");
  const archiveList = document.getElementById("archive-list");
  const archivesStatus = document.getElementById("archives-status");
  const archivesError = document.getElementById("archives-error");
  const shareModeEmail = document.getElementById("share-mode-email");
  const mailDisabledHint = document.getElementById("mail-disabled-hint");

  let mailEnabled = false;

  /** @type {File[]} */
  let files = [];
  let compressing = false;
  let zipNameTouched = false;

  function formatBytes(bytes) {
    if (bytes < 1024) return `${bytes} B`;
    if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
    return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
  }

  function formatWhen(iso) {
    return new Date(iso).toLocaleString("es-ES", { dateStyle: "short", timeStyle: "short" });
  }

  function shareUrl(id) {
    return `${window.location.origin}/d/${id}`;
  }

  function shareMode() {
    const selected = job.querySelector('input[name="share-mode"]:checked');
    return selected ? selected.value : "link";
  }

  function setArchivesError(message) {
    if (!message) {
      archivesError.hidden = true;
      archivesError.textContent = "";
      return;
    }
    archivesError.hidden = false;
    archivesError.textContent = message;
  }

  function loadStored() {
    try {
      const raw = localStorage.getItem(STORAGE_KEY);
      if (!raw) return [];
      const parsed = JSON.parse(raw);
      return Array.isArray(parsed) ? parsed : [];
    } catch {
      return [];
    }
  }

  function saveStored(items) {
    localStorage.setItem(STORAGE_KEY, JSON.stringify(items));
  }

  function rememberTransfer(payload) {
    const items = loadStored().filter((item) => item.id !== payload.id);
    items.unshift({
      id: payload.id,
      ownerToken: payload.ownerToken,
      filename: payload.filename,
      sizeBytes: payload.sizeBytes,
      expiresAt: payload.expiresAt,
      shareMode: payload.shareMode,
      passwordProtected: payload.passwordProtected,
      maxDownloadsPerPerson: payload.maxDownloadsPerPerson,
      emailsSent: payload.emailsSent,
    });
    saveStored(items);
  }

  function forgetTransfer(id) {
    saveStored(loadStored().filter((item) => item.id !== id));
  }

  function ownerHeaders(item) {
    return { "X-Owner-Token": item.ownerToken };
  }

  async function loadArchives() {
    setArchivesError("");
    const now = Date.now();
    let items = loadStored().filter((item) => {
      const expires = Date.parse(item.expiresAt);
      return Number.isNaN(expires) || expires > now;
    });
    if (items.length !== loadStored().length) saveStored(items);

    const alive = [];
    for (const item of items) {
      try {
        const response = await fetch(`/api/files/${item.id}/share-info`);
        if (response.status === 404 || response.status === 410) continue;
        alive.push(item);
      } catch {
        alive.push(item);
      }
    }
    if (alive.length !== items.length) saveStored(alive);
    renderArchives(alive);
  }

  function renderArchives(items) {
    archiveList.replaceChildren();
    const emptyList = items.length === 0;
    archivesStatus.hidden = !emptyList;
    archivesStatus.textContent = emptyList ? "Todavía no hay envíos en este navegador." : "";
    items.forEach((item) => {
      const row = document.createElement("li");
      const head = document.createElement("div");
      head.className = "archive-row";
      const name = document.createElement("span");
      name.className = "name";
      name.textContent = item.filename;
      const meta = document.createElement("span");
      meta.className = "size";
      const extras = [
        formatBytes(item.sizeBytes),
        `caduca ${formatWhen(item.expiresAt)}`,
        `${item.maxDownloadsPerPerson || "?"} desc./persona`,
      ];
      if (item.passwordProtected) extras.push("con contraseña");
      if (item.shareMode === "email") extras.push(`${item.emailsSent || 0} correo(s)`);
      meta.textContent = extras.join(" · ");

      const contents = document.createElement("button");
      contents.type = "button";
      contents.textContent = "Contenido";
      contents.setAttribute("aria-expanded", "false");
      const download = document.createElement("button");
      download.type = "button";
      download.textContent = "Descargar";
      download.addEventListener("click", () => downloadAsOwner(item));
      const remove = document.createElement("button");
      remove.type = "button";
      remove.textContent = "Borrar";
      remove.addEventListener("click", () => deleteArchive(item));
      const entries = document.createElement("ul");
      entries.className = "entry-list";
      entries.hidden = true;
      contents.addEventListener("click", () => toggleEntries(item, contents, entries));
      head.append(name, meta, contents, download, remove);

      const share = document.createElement("div");
      share.className = "share-row";
      const link = document.createElement("input");
      link.type = "text";
      link.readOnly = true;
      link.value = shareUrl(item.id);
      link.setAttribute("aria-label", `Enlace de ${item.filename}`);
      const copy = document.createElement("button");
      copy.type = "button";
      copy.textContent = "Copiar enlace";
      copy.addEventListener("click", () => copyShareLink(link.value, copy));
      share.append(link, copy);

      row.append(head, share, entries);
      archiveList.append(row);
    });
  }

  async function copyShareLink(url, button) {
    try {
      await navigator.clipboard.writeText(url);
      const previous = button.textContent;
      button.textContent = "Copiado";
      window.setTimeout(() => { button.textContent = previous; }, 1500);
    } catch {
      setArchivesError("No se pudo copiar el enlace. Cópialo a mano del campo.");
    }
  }

  async function toggleEntries(item, button, listEl) {
    if (!listEl.hidden) {
      listEl.hidden = true;
      button.setAttribute("aria-expanded", "false");
      return;
    }
    setArchivesError("");
    try {
      const response = await fetch(`/api/files/${item.id}/entries`, { headers: ownerHeaders(item) });
      const payload = await response.json().catch(() => ({}));
      if (response.status === 404 || response.status === 410) {
        forgetTransfer(item.id);
        await loadArchives();
        throw new Error(payload.error || "Este envío ya no está disponible.");
      }
      if (!response.ok) throw new Error(payload.error || "No se pudo leer el contenido del ZIP.");
      listEl.replaceChildren();
      const entries = payload.entries || [];
      if (entries.length === 0) {
        const emptyRow = document.createElement("li");
        emptyRow.textContent = "Este ZIP no contiene ficheros.";
        listEl.append(emptyRow);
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
          listEl.append(row);
        });
      }
      listEl.hidden = false;
      button.setAttribute("aria-expanded", "true");
    } catch (error) {
      setArchivesError(error.message);
    }
  }

  async function downloadAsOwner(item) {
    setArchivesError("");
    try {
      const response = await fetch(`/api/files/${item.id}`, { headers: ownerHeaders(item) });
      if (!response.ok) {
        const payload = await response.json().catch(() => ({}));
        throw new Error(payload.error || "No se pudo descargar.");
      }
      const blob = await response.blob();
      const url = URL.createObjectURL(blob);
      const a = document.createElement("a");
      a.href = url;
      a.download = item.filename;
      a.click();
      URL.revokeObjectURL(url);
    } catch (error) {
      setArchivesError(error.message);
    }
  }

  async function deleteArchive(item) {
    setArchivesError("");
    const response = await fetch(`/api/files/${item.id}`, {
      method: "DELETE",
      headers: ownerHeaders(item),
    });
    if (response.status === 404) {
      forgetTransfer(item.id);
      await loadArchives();
      return;
    }
    if (!response.ok) {
      const payload = await response.json().catch(() => ({}));
      setArchivesError(payload.error || "No se pudo borrar el ZIP.");
      return;
    }
    forgetTransfer(item.id);
    await loadArchives();
  }

  function totalBytes() {
    return files.reduce((sum, file) => sum + file.size, 0);
  }

  function setError(message) {
    if (!message) {
      errorBox.hidden = true;
      errorBox.textContent = "";
      return;
    }
    errorBox.hidden = false;
    errorBox.textContent = message;
  }

  function render() {
    list.replaceChildren();
    files.forEach((file, index) => {
      const row = document.createElement("li");
      const name = document.createElement("span");
      name.className = "name";
      name.textContent = file.name;
      const size = document.createElement("span");
      size.className = "size";
      size.textContent = formatBytes(file.size);
      const remove = document.createElement("button");
      remove.type = "button";
      remove.textContent = "Quitar";
      remove.addEventListener("click", () => {
        files.splice(index, 1);
        setError("");
        render();
      });
      row.append(name, size, remove);
      list.append(row);
    });
    const count = files.length;
    const hasFiles = count > 0;
    empty.hidden = hasFiles;
    clearBtn.hidden = !hasFiles;
    compressBtn.disabled = !hasFiles || compressing;
    listMeta.textContent = hasFiles
      ? `${count} archivo${count === 1 ? "" : "s"} · ${formatBytes(totalBytes())}`
      : "Ningún archivo todavía";
    if (!zipNameTouched) zipName.value = suggestedZipName();
  }

  function suggestedZipName() {
    if (files.length === 1) {
      const original = files[0].name;
      const dot = original.lastIndexOf(".");
      const stem = (dot > 0 ? original.slice(0, dot) : original)
        .replace(/[^\p{L}\p{N} ._\-]/gu, "")
        .replace(/ +/g, " ")
        .trim();
      return `${stem || "archivo"}.zip`;
    }
    if (files.length > 1) return "archivos.zip";
    return DEFAULT_ZIP_NAME;
  }

  function addFiles(fileList) {
    const incoming = Array.from(fileList);
    if (incoming.length === 0) return;
    for (const file of incoming) {
      if (file.size === 0) {
        setError(`“${file.name}” está vacío y no se puede comprimir.`);
        return;
      }
      if (file.size > MAX_FILE) {
        setError(`“${file.name}” supera el límite de 10 MB por archivo.`);
        return;
      }
    }
    const nextTotal = totalBytes() + incoming.reduce((sum, file) => sum + file.size, 0);
    if (nextTotal > MAX_TOTAL) {
      setError("El conjunto superaría el límite de 50 MB.");
      return;
    }
    files.push(...incoming);
    setError("");
    render();
  }

  function toLocalInputValue(date) {
    const pad = (n) => String(n).padStart(2, "0");
    return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`
      + `T${pad(date.getHours())}:${pad(date.getMinutes())}`;
  }

  function syncCustomExpiryBounds() {
    const now = Date.now();
    const min = new Date(now + MIN_TTL_MS + CUSTOM_MIN_MARGIN_MS);
    min.setSeconds(0, 0);
    min.setMinutes(min.getMinutes() + 1);
    const max = new Date(now + MAX_TTL_MS);
    max.setSeconds(0, 0);
    expiryCustom.min = toLocalInputValue(min);
    expiryCustom.max = toLocalInputValue(max);
    if (!expiryCustom.value) {
      expiryCustom.value = toLocalInputValue(new Date(now + 24 * 60 * 60 * 1000));
    }
  }

  function expiresIn() {
    if (expiry.value !== "custom") return expiry.value;
    if (!expiryCustom.value) throw new Error("Elige la fecha y hora de caducidad.");
    const ms = new Date(expiryCustom.value).getTime() - Date.now();
    if (Number.isNaN(ms) || ms < MIN_TTL_MS) {
      throw new Error("La caducidad debe ser al menos dentro de 5 minutos.");
    }
    if (ms > MAX_TTL_MS) throw new Error("La caducidad no puede superar los 7 días.");
    return `PT${Math.floor(ms / 1000)}S`;
  }

  function syncShareModeUi() {
    const email = shareMode() === "email";
    emailsField.hidden = !email || !mailEnabled;
  }

  async function loadMailStatus() {
    try {
      const response = await fetch("/api/mail/status");
      const payload = await response.json().catch(() => ({}));
      mailEnabled = Boolean(payload.enabled);
    } catch {
      mailEnabled = false;
    }
    shareModeEmail.disabled = !mailEnabled;
    mailDisabledHint.hidden = mailEnabled;
    if (!mailEnabled && shareMode() === "email") {
      const linkOption = job.querySelector('input[name="share-mode"][value="link"]');
      if (linkOption) linkOption.checked = true;
    }
    syncShareModeUi();
  }

  job.querySelectorAll('input[name="share-mode"]').forEach((input) => {
    input.addEventListener("change", syncShareModeUi);
  });

  expiry.addEventListener("change", () => {
    const custom = expiry.value === "custom";
    expiryCustomField.hidden = !custom;
    if (custom) {
      syncCustomExpiryBounds();
      expiryCustom.focus();
    }
  });

  zipName.addEventListener("input", () => { zipNameTouched = true; });

  picker.addEventListener("change", () => {
    addFiles(picker.files);
    picker.value = "";
  });

  ["dragenter", "dragover"].forEach((type) => {
    drop.addEventListener(type, (event) => {
      event.preventDefault();
      drop.classList.add("is-hot");
    });
  });
  ["dragleave", "drop"].forEach((type) => {
    drop.addEventListener(type, (event) => {
      event.preventDefault();
      drop.classList.remove("is-hot");
    });
  });
  drop.addEventListener("drop", (event) => addFiles(event.dataTransfer.files));

  clearBtn.addEventListener("click", () => {
    files = [];
    zipNameTouched = false;
    setError("");
    render();
  });

  job.addEventListener("submit", async (event) => {
    event.preventDefault();
    if (files.length === 0 || compressing) {
      setError("Añade al menos un archivo antes de comprimir.");
      return;
    }

    let ttl;
    try {
      ttl = expiresIn();
    } catch (error) {
      setError(error.message);
      return;
    }

    const maxDownloads = Number(maxDownloadsInput.value);
    if (!Number.isInteger(maxDownloads) || maxDownloads < 1 || maxDownloads > 100) {
      setError("El límite de descargas por persona debe ser un entero entre 1 y 100.");
      return;
    }

    const mode = shareMode();
    const password = passwordInput.value;
    if (password && (password.length < 4 || password.length > 72)) {
      setError("La contraseña debe tener entre 4 y 72 caracteres.");
      return;
    }
    if (mode === "email" && !emailsInput.value.trim()) {
      setError("Indica al menos un correo electrónico.");
      return;
    }

    const name = zipName.value.trim();
    if (name) {
      const stem = name.toLowerCase().endsWith(".zip") ? name.slice(0, -4).trim() : name;
      const finalName = `${stem}.zip`.toLowerCase();
      const now = Date.now();
      const duplicate = loadStored().some((item) => {
        const expires = Date.parse(item.expiresAt);
        if (!Number.isNaN(expires) && expires <= now) return false;
        return (item.filename || "").toLowerCase() === finalName;
      });
      if (duplicate) {
        setError(`Ya tienes un envío con el nombre “${stem}.zip”. Elige otro nombre.`);
        return;
      }
    }

    const body = new FormData();
    files.forEach((file) => body.append("files", file, file.name));
    if (name) body.append("filename", name);
    body.append("expiresIn", ttl);
    body.append("shareMode", mode);
    body.append("maxDownloadsPerPerson", String(maxDownloads));
    if (password) body.append("password", password);
    if (mode === "email") body.append("emails", emailsInput.value.trim());

    compressing = true;
    compressBtn.disabled = true;
    compressBtn.setAttribute("aria-busy", "true");
    compressBtn.textContent = "Creando envío…";
    job.setAttribute("aria-busy", "true");
    setError("");

    const controller = new AbortController();
    // Render + SMTP pueden tardar; si no hay respuesta, la UI no debe quedar colgada.
    const timeoutId = window.setTimeout(() => controller.abort(), 60000);

    try {
      const response = await fetch("/api/files/compress", {
        method: "POST",
        body,
        signal: controller.signal,
      });
      const payload = await response.json().catch(() => ({}));
      if (!response.ok) throw new Error(payload.error || "No se pudo crear el envío.");

      rememberTransfer(payload);
      files = [];
      zipNameTouched = false;
      passwordInput.value = "";
      render();
      await loadArchives();
      const reduceMotion = window.matchMedia("(prefers-reduced-motion: reduce)").matches;
      document.getElementById("archives").scrollIntoView({
        behavior: reduceMotion ? "auto" : "smooth",
        block: "start",
      });
    } catch (error) {
      if (error.name === "AbortError") {
        setError("La creación del envío tardó demasiado (posible fallo de correo SMTP). Inténtalo de nuevo o usa el enlace.");
      } else {
        setError(error.message);
      }
    } finally {
      window.clearTimeout(timeoutId);
      compressing = false;
      compressBtn.removeAttribute("aria-busy");
      compressBtn.textContent = "2. Crear envío";
      job.removeAttribute("aria-busy");
      compressBtn.disabled = files.length === 0;
    }
  });

  loadMailStatus();
  render();
  loadArchives();
})();
