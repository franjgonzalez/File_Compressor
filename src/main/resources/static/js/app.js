/**
 * Cliente de la interfaz. Habla solo con /api/files; "Mis envíos" vive en
 * localStorage (id + ownerToken). No hay listado global en el servidor.
 *
 * MAX_FILE / MAX_TOTAL deben coincidir con spring.servlet.multipart.* en
 * application.properties. Aquí se avisa antes de enviar; el servidor valida otra vez.
 *
 * Los nombres de fichero se pintan con textContent (nunca innerHTML) para no
 * interpretar HTML del nombre. zipNameTouched evita pisar un nombre que el
 * usuario ya ha editado cuando se añaden o quitan archivos.
 */
(() => {
  /** @const {number} 10 MB — mismo valor que spring.servlet.multipart.max-file-size */
  const MAX_FILE = 10 * 1024 * 1024;
  /** @const {number} 50 MB — mismo valor que spring.servlet.multipart.max-request-size */
  const MAX_TOTAL = 50 * 1024 * 1024;
  const DEFAULT_ZIP_NAME = "archivo.zip";
  /** @const {number} 5 min — mismo valor que app.storage.min-ttl */
  const MIN_TTL_MS = 5 * 60 * 1000;
  /** @const {number} 7 días — mismo valor que app.storage.max-ttl */
  const MAX_TTL_MS = 7 * 24 * 60 * 60 * 1000;
  /**
   * Margen del mínimo del selector personalizado: entre elegir la fecha y enviar pasa
   * tiempo, y el servidor rechaza cualquier duración por debajo de MIN_TTL_MS.
   */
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
  const archiveList = document.getElementById("archive-list");
  const archivesStatus = document.getElementById("archives-status");
  const archivesError = document.getElementById("archives-error");

  /** @type {File[]} */
  let files = [];
  let compressing = false;
  let zipNameTouched = false;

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

  function shareUrl(id) {
    return `${window.location.origin}/d/${id}`;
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

  /**
   * @returns {{id: string, ownerToken: string, filename: string, sizeBytes: number, expiresAt: string}[]}
   */
  function loadStored() {
    try {
      const raw = localStorage.getItem(STORAGE_KEY);
      if (!raw) {
        return [];
      }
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
    });
    saveStored(items);
  }

  function forgetTransfer(id) {
    saveStored(loadStored().filter((item) => item.id !== id));
  }

  /**
   * Pinta "Mis envíos" desde localStorage. Omite caducados y limpia entradas
   * que el servidor ya no reconoce (404/410).
   */
  async function loadArchives() {
    setArchivesError("");
    const now = Date.now();
    let items = loadStored().filter((item) => {
      const expires = Date.parse(item.expiresAt);
      return Number.isNaN(expires) || expires > now;
    });
    if (items.length !== loadStored().length) {
      saveStored(items);
    }

    const alive = [];
    for (const item of items) {
      try {
        const response = await fetch(`/api/files/${item.id}/entries`);
        if (response.status === 404 || response.status === 410) {
          continue;
        }
        if (!response.ok) {
          alive.push(item);
          continue;
        }
        alive.push(item);
      } catch {
        alive.push(item);
      }
    }
    if (alive.length !== items.length) {
      saveStored(alive);
    }
    renderArchives(alive);
  }

  function renderArchives(items) {
    archiveList.replaceChildren();
    const emptyList = items.length === 0;
    archivesStatus.hidden = !emptyList;
    archivesStatus.textContent = emptyList
      ? "Todavía no hay envíos en este navegador."
      : "";
    items.forEach((item) => {
      const row = document.createElement("li");
      const head = document.createElement("div");
      head.className = "archive-row";
      const name = document.createElement("span");
      name.className = "name";
      name.textContent = item.filename;
      const meta = document.createElement("span");
      meta.className = "size";
      meta.textContent = `${formatBytes(item.sizeBytes)} · caduca ${formatWhen(item.expiresAt)}`;
      const contents = document.createElement("button");
      contents.type = "button";
      contents.textContent = "Contenido";
      contents.setAttribute("aria-expanded", "false");
      contents.setAttribute("aria-label", `Ver contenido de ${item.filename}`);
      const download = document.createElement("a");
      download.href = `/api/files/${item.id}`;
      download.setAttribute("download", item.filename);
      download.textContent = "Descargar";
      const remove = document.createElement("button");
      remove.type = "button";
      remove.textContent = "Borrar";
      remove.setAttribute("aria-label", `Borrar ${item.filename}`);
      remove.addEventListener("click", () => deleteArchive(item));
      const entries = document.createElement("ul");
      entries.className = "entry-list";
      entries.hidden = true;
      contents.addEventListener("click", () => toggleEntries(item.id, contents, entries));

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
      copy.setAttribute("aria-label", `Copiar enlace de ${item.filename}`);
      copy.addEventListener("click", () => copyShareLink(link.value, copy));

      head.append(name, meta, contents, download, remove);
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
      window.setTimeout(() => {
        button.textContent = previous;
      }, 1500);
    } catch {
      setArchivesError("No se pudo copiar el enlace. Cópialo a mano del campo.");
    }
  }

  async function toggleEntries(id, button, listEl) {
    if (!listEl.hidden) {
      listEl.hidden = true;
      button.setAttribute("aria-expanded", "false");
      return;
    }
    setArchivesError("");
    try {
      const response = await fetch(`/api/files/${id}/entries`);
      const payload = await response.json().catch(() => ({}));
      if (response.status === 404 || response.status === 410) {
        forgetTransfer(id);
        await loadArchives();
        throw new Error(payload.error || "Este envío ya no está disponible.");
      }
      if (!response.ok) {
        throw new Error(payload.error || "No se pudo leer el contenido del ZIP.");
      }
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

  async function deleteArchive(item) {
    setArchivesError("");
    const response = await fetch(`/api/files/${item.id}`, {
      method: "DELETE",
      headers: { "X-Owner-Token": item.ownerToken },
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

  /**
   * Pinta la lista y habilita o no el botón de comprimir.
   * Los nombres se asignan con textContent (no innerHTML) para no interpretar HTML del fichero.
   */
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
      remove.setAttribute("aria-label", `Quitar ${file.name}`);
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
    syncZipName();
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
    if (files.length > 1) {
      return "archivos.zip";
    }
    return DEFAULT_ZIP_NAME;
  }

  function syncZipName() {
    if (!zipNameTouched) {
      zipName.value = suggestedZipName();
    }
  }

  function addFiles(fileList) {
    const incoming = Array.from(fileList);
    if (incoming.length === 0) {
      return;
    }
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

  /** Valor para input[type=datetime-local]: hora local, sin segundos ni zona. */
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

  /**
   * Duración ISO-8601 para el campo expiresIn. La fecha personalizada se envía como
   * segundos desde ahora (PT{n}S): el servidor calcula expiresAt con su propio reloj.
   */
  function expiresIn() {
    if (expiry.value !== "custom") {
      return expiry.value;
    }
    if (!expiryCustom.value) {
      throw new Error("Elige la fecha y hora de caducidad.");
    }
    const ms = new Date(expiryCustom.value).getTime() - Date.now();
    if (Number.isNaN(ms) || ms < MIN_TTL_MS) {
      throw new Error("La caducidad debe ser al menos dentro de 5 minutos.");
    }
    if (ms > MAX_TTL_MS) {
      throw new Error("La caducidad no puede superar los 7 días.");
    }
    return `PT${Math.floor(ms / 1000)}S`;
  }

  expiry.addEventListener("change", () => {
    const custom = expiry.value === "custom";
    expiryCustomField.hidden = !custom;
    if (custom) {
      syncCustomExpiryBounds();
      expiryCustom.focus();
    }
  });

  zipName.addEventListener("input", () => {
    zipNameTouched = true;
  });

  picker.addEventListener("change", () => {
    addFiles(picker.files);
    // Permite volver a elegir el mismo fichero en una segunda selección.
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

  drop.addEventListener("drop", (event) => {
    addFiles(event.dataTransfer.files);
  });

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

    const body = new FormData();
    // El API espera el campo "files" (mismo nombre en FileController).
    files.forEach((file) => body.append("files", file, file.name));
    const name = zipName.value.trim();
    if (name) {
      body.append("filename", name);
    }
    body.append("expiresIn", ttl);

    compressing = true;
    compressBtn.disabled = true;
    compressBtn.setAttribute("aria-busy", "true");
    compressBtn.textContent = "Comprimiendo…";
    job.setAttribute("aria-busy", "true");
    setError("");

    try {
      const response = await fetch("/api/files/compress", {
        method: "POST",
        body,
      });
      const payload = await response.json().catch(() => ({}));
      if (!response.ok) {
        throw new Error(payload.error || "No se pudo comprimir. Inténtalo de nuevo.");
      }

      rememberTransfer(payload);
      files = [];
      zipNameTouched = false;
      render();
      await loadArchives();
      const reduceMotion = window.matchMedia("(prefers-reduced-motion: reduce)").matches;
      document.getElementById("archives").scrollIntoView({
        behavior: reduceMotion ? "auto" : "smooth",
        block: "start",
      });
    } catch (error) {
      setError(error.message);
    } finally {
      compressing = false;
      compressBtn.removeAttribute("aria-busy");
      compressBtn.textContent = "2. Comprimir a ZIP";
      job.removeAttribute("aria-busy");
      compressBtn.disabled = files.length === 0;
    }
  });

  render();
  loadArchives();
})();
