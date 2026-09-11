/**
 * Compresor de archivos.
 * <p>
 * Recibe uno o varios ficheros, los empaqueta en un ZIP, los guarda en disco
 * un tiempo limitado y permite listarlos, inspeccionarlos, descargarlos y borrarlos.
 * <p>
 * Capas, de fuera hacia dentro: {@code controller} (HTTP) → {@code service}
 * (reglas de ZIP y persistencia) → {@code dto} / {@code exception}.
 * La UI estática vive en {@code src/main/resources/static} y llama al mismo API.
 */
package org.example.file_compressor;
