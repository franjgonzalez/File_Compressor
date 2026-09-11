/**
 * Capa HTTP. Traduce peticiones a llamadas de servicio y cabeceras de respuesta.
 * No valida subidas ni toca el disco: eso está en {@code CompressionService} y
 * {@code StorageService} para que la UI y cualquier otro cliente compartan las mismas reglas.
 */
package org.example.file_compressor.controller;
