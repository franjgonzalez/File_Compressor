# File Compressor

API y página web para **juntar uno o varios archivos en un ZIP** y descargarlo. No comprime imágenes de forma específica ni cambia el contenido de cada fichero: solo los empaqueta.

Pensado como proyecto de práctica con Spring Boot. El alcance actual es deliberadamente estrecho: subida → ZIP en disco → descarga.

## Requisitos

- Java 21 o superior
- Maven 3.9+ (o el wrapper `mvnw` / `mvnw.cmd` incluido)

## Cómo ejecutarlo

En Windows:

```powershell
.\mvnw.cmd test
.\mvnw.cmd spring-boot:run
```

En macOS o Linux:

```bash
./mvnw test
./mvnw spring-boot:run
```

La aplicación escucha en **http://localhost:8080/** por defecto.

Si el puerto 8080 está ocupado:

```powershell
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.arguments=--server.port=8081"
```

La interfaz está en `/`. Los ZIP se guardan en `./storage` (ignorado por git).

## Cómo usarlo

### Interfaz

1. Abre http://localhost:8080/
2. Arrastra o selecciona archivos (máximo 10 MB cada uno, 50 MB en total)
3. Pulsa **Comprimir a ZIP**
4. Descarga el archivo generado

### API

**Comprimir** — `POST /api/files/compress`  
`multipart/form-data`, campo `files` (uno o varios).

Respuesta `201 Created`:

```json
{
  "id": "c2220009-9286-4859-8fbd-77bae307e895",
  "filename": "c2220009-9286-4859-8fbd-77bae307e895.zip",
  "sizeBytes": 166
}
```

Cabecera `Location: /api/files/{id}`.

**Descargar** — `GET /api/files/{id}`  
Devuelve `application/zip` con `Content-Disposition: attachment`.

Errores en JSON `{ "error": "mensaje" }`:

| Situación              | HTTP |
|------------------------|------|
| Sin archivos o vacíos  | 400  |
| ZIP inexistente o id no válido | 404 |
| Archivo demasiado grande | 413 |

Ejemplo con curl:

```powershell
curl -F "files=@.\pom.xml" -F "files=@.\.gitignore" http://localhost:8080/api/files/compress
curl -O -J http://localhost:8080/api/files/{id}
```

## Arquitectura

Flujo: `UI o cliente HTTP` → `FileController` → `CompressionService` → `StorageService` (disco) → ZIP.

| Capa | Paquete / ruta | Responsabilidad |
|------|----------------|-----------------|
| HTTP | `controller` | Rutas, multipart, descarga |
| Dominio | `service` | Validar, crear ZIP, persistir |
| Disco | `StorageService` | Carpeta `app.storage.directory`, ids UUID |
| Errores | `exception` | Excepciones de negocio y JSON uniforme |
| Contratos | `dto` | Cuerpos JSON de éxito y error |
| UI | `src/main/resources/static` | HTML/CSS/JS servidos por Spring |

`java.util.zip` es la única librería de compresión. No hay base de datos, autenticación ni cola de trabajos.

### Dónde tocar qué

- Cambiar límites de tamaño: `application.properties` **y** las constantes de `static/js/app.js` (la UI valida en cliente).
- Cambiar validación de nombres o entradas ZIP: `CompressionService`.
- Cambiar cómo se guardan los ficheros: `StorageService`.
- Cambiar mensajes HTTP: `GlobalExceptionHandler` y las excepciones de negocio.
- Cambiar la página: `static/index.html`, `css/app.css`, `js/app.js`.

## Configuración

`src/main/resources/application.properties`:

| Propiedad | Valor por defecto | Significado |
|-----------|-------------------|-------------|
| `spring.servlet.multipart.max-file-size` | `10MB` | Tope por archivo (Spring) |
| `spring.servlet.multipart.max-request-size` | `50MB` | Tope por petición |
| `app.storage.directory` | `./storage` | Carpeta de los ZIP |

Los tests no usan `./storage`: apuntan a un directorio temporal (`@TempDir`).

## Estructura

```
src/main/java/org/example/file_compressor/
  FileCompressorApplication.java   arranque Spring Boot
  controller/FileController.java   POST /compress y GET /{id}
  service/CompressionService.java  ZIP + validación
  service/StorageService.java      disco local
  dto/                             JSON de respuesta
  exception/                       errores de negocio y @RestControllerAdvice
src/main/resources/static/         interfaz
src/test/java/.../controller/      tests MockMvc del flujo
```

## Tests

```powershell
.\mvnw.cmd test
```

`FileControllerTest` cubre: compresión y descarga con contenido del ZIP, petición sin archivos, archivo vacío, id desconocido y que `/` sirve la UI.

Los tests de Spring Boot 4 necesitan `spring-boot-starter-webmvc-test`. `@AutoConfigureMockMvc` está en `org.springframework.boot.webmvc.test.autoconfigure`.

## Fuera de alcance (a propósito)

- Comprimir o redimensionar imágenes
- Descomprimir un ZIP
- Borrar o caducar ZIP antiguos
- Autenticación, CORS avanzado, base de datos
- Docker o CI

Si añades alguna de esas piezas, encájala en el servicio que ya posee esa invariante (`StorageService` para el disco, `CompressionService` para el formato ZIP) en lugar de meter lógica en el controlador.
