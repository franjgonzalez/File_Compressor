/**
 * Compresor de archivos: recibe uno o varios ficheros, los empaqueta en un ZIP
 * y permite descargarlo. Punto de entrada de Spring Boot.
 *
 * Capas (de fuera hacia dentro):
 * {@code controller} → {@code service} → disco local vía {@code StorageService}.
 */
package org.example.file_compressor;
