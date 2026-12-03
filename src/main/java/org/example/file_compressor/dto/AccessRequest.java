package org.example.file_compressor.dto;

/**
 * Desbloqueo de un envío: correo (modo enlace o sin token), token del correo y contraseña.
 */
public record AccessRequest(
        String email,
        String password,
        String recipientToken
) {
}
