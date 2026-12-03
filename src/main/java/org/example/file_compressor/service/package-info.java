/**
 * Lógica de negocio y persistencia.
 * <p>
 * {@link org.example.file_compressor.service.CompressionService} posee el formato ZIP
 * (nombres de entrada, empaquetado, listado de contenido).
 * {@link org.example.file_compressor.service.StorageService} posee el disco
 * (UUID, sidecar JSON, caducidad, token de propietario, borrado).
 * {@link org.example.file_compressor.service.ExpiredArchiveCleanupJob} solo programa
 * {@code deleteExpired()}; no contiene reglas propias.
 */
package org.example.file_compressor.service;
