/**
 * Contratos JSON del API. Los records se serializan en HTTP con Jackson 3.
 * El sidecar de disco ({@code uuid.json}) replica el esquema de
 * {@link org.example.file_compressor.dto.CompressResponse} más {@code ownerTokenHash},
 * pero lo escribe
 * {@code StorageService} a mano: no reutilizar estos records para I/O de fichero
 * si se añade un campo que requiera escape.
 */
package org.example.file_compressor.dto;
