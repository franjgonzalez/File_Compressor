/**
 * Cliente de la UI. Habla con el mismo origen: POST /api/files/compress y GET /api/files/{id}.
 *
 * Los topes MAX_FILE / MAX_TOTAL deben coincidir con application.properties.
 * Se validan aquí para avisar antes de enviar; el servidor vuelve a validar.
 */
(() => {
  /** @const {number} 10 MB — mismo valor que spring.servlet.multipart.max-file-size */
  const MAX_FILE = 10 * 1024 * 1024;
  /** @const {number} 50 MB — mismo valor que spring.servlet.multipart.max-request-size */
  const MAX_TOTAL = 50 * 1024 * 1024;

  const picker = document.getElementById("picker");
  const drop = document.getElementById("drop");
  const list = document.getElementById("file-list");
  const listMeta = document.getElementById("list-meta");
  const empty = document.getElementById("empty");
  const errorBox = document.getElementById("error");
  const compressBtn = document.getElementById("compress-btn");
  const clearBtn = document.getElementById("clear-btn");
  const job = document.getElementById("job");
  const result = document.getElementById("result");
  const resultId = document.getElementById("result-id");
  const resultName = document.getElementById("result-name");
  const resultSize = document.getElementById("result-size");
  const download = document.getElementById("download");

  /** @type {File[]} */
  let files = [];
  let compressing = false;

  function formatBytes(bytes) {
    if (bytes < 1024) {
      return `${bytes} B`;
    }
    if (bytes < 1024 * 1024) {
      return `${(bytes / 1024).toFixed(1)} KB`;
    }
    return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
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

      result.hidden = false;
      resultId.textContent = payload.id;
      resultName.textContent = payload.filename;
      resultSize.textContent = formatBytes(payload.sizeBytes);
      download.href = `/api/files/${payload.id}`;
      download.setAttribute("download", payload.filename);
      files = [];
      render();
      const reduceMotion = window.matchMedia("(prefers-reduced-motion: reduce)").matches;
      result.scrollIntoView({ behavior: reduceMotion ? "auto" : "smooth", block: "start" });
      download.focus();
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
})();
