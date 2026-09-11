/**
 * Cliente de la interfaz. Habla solo con /api/files; no hay estado en el servidor
 * más allá de los ZIP en disco.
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
   * Carga GET /api/files y pinta ZIP vigentes con contenido, descarga y borrado.
   */
  async function loadArchives() {
    try {
      const response = await fetch("/api/files");
      const payload = await response.json().catch(() => ({}));
      if (!response.ok) {
        throw new Error(payload.error || "No se pudo cargar el listado.");
      }
      setArchivesError("");
      renderArchives(payload.items || []);
    } catch (error) {
      setArchivesError(error.message);
    }
  }

  function renderArchives(items) {
    archiveList.replaceChildren();
    const emptyList = items.length === 0;
    archivesStatus.hidden = !emptyList;
    archivesStatus.textContent = emptyList
      ? "Todavía no hay archivos comprimidos."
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
      remove.addEventListener("click", () => deleteArchive(item.id));
      const entries = document.createElement("ul");
      entries.className = "entry-list";
      entries.hidden = true;
      contents.addEventListener("click", () => toggleEntries(item.id, contents, entries));
      head.append(name, meta, contents, download, remove);
      row.append(head, entries);
      archiveList.append(row);
    });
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

  async function deleteArchive(id) {
    setArchivesError("");
    const response = await fetch(`/api/files/${id}`, { method: "DELETE" });
    if (!response.ok) {
      const payload = await response.json().catch(() => ({}));
      setArchivesError(payload.error || "No se pudo borrar el ZIP.");
      return;
    }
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

    const body = new FormData();
    // El API espera el campo "files" (mismo nombre en FileController).
    files.forEach((file) => body.append("files", file, file.name));
    const name = zipName.value.trim();
    if (name) {
      body.append("filename", name);
    }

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
