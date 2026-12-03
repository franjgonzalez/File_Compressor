package org.example.file_compressor.dto;

/**
 * Credencial de destinatario tras un acceso correcto.
 *
 * @param recipientToken     secreto para {@code X-Recipient-Token}
 * @param downloadsRemaining descargas que aún puede hacer esta persona
 */
public record AccessResponse(
        String recipientToken,
        int downloadsRemaining
) {
}
