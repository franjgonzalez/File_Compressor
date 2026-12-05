package org.example.file_compressor.filter;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Sirve la aplicación también bajo {@code /file-compressor}.
 * Cloudflare reenvía ese prefijo tal cual; aquí se recorta y se entrega la ruta real
 * ({@code /}, {@code /api/...}, {@code /d/{id}}, estáticos). Las rutas sin prefijo siguen igual,
 * así que la URL directa de Render no se rompe.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class PublicPrefixForwardFilter extends OncePerRequestFilter {

    static final String PREFIX = "/file-compressor";

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if (request.getDispatcherType() != DispatcherType.REQUEST) {
            return true;
        }
        String uri = request.getRequestURI();
        return !(uri.equals(PREFIX) || uri.startsWith(PREFIX + "/"));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String stripped = request.getRequestURI().substring(PREFIX.length());
        if (stripped.isEmpty()) {
            stripped = "/";
        }
        request.getRequestDispatcher(stripped).forward(request, response);
    }
}
