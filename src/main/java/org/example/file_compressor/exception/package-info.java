/**
 * Excepciones de dominio. El controlador no las captura: {@link org.example.file_compressor.exception.GlobalExceptionHandler}
 * las convierte en JSON con un único campo {@code error} y en el código HTTP documentado.
 * <p>
 * Añadir una regla de negocio nueva implica una excepción aquí y un {@code @ExceptionHandler}.
 */
package org.example.file_compressor.exception;
