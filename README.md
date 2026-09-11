# File Compressor

Servicio web para empaquetar uno o varios archivos en un ZIP y descargarlo. Conserva el contenido original de cada fichero; no recodifica imágenes ni aplica compresión específica por tipo.

Incluye una interfaz en el navegador y una API REST. Los archivos resultantes se almacenan en disco local.

## Requisitos

- Java 21 o superior
- Maven 3.9 o superior (el repositorio incluye el wrapper `mvnw` / `mvnw.cmd`)

## Inicio rápido

Windows:

```powershell
.\mvnw.cmd test
.\mvnw.cmd spring-boot:run
```

macOS y Linux:

```bash
./mvnw test
./mvnw spring-boot:run
```

Por defecto el servicio queda disponible en [http://localhost:8080/](http://localhost:8080/).

Puerto alternativo:

```powershell
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.arguments=--server.port=8081"
```

La interfaz se sirve en `/`. Los ZIP se escriben en `./storage` (excluida del control de versiones).

## Uso

### Interfaz

1. Abrir [http://localhost:8080/](http://localhost:8080/).
2. Arrastrar o seleccionar los archivos (hasta 10 MB por archivo y 50 MB por petición).
3. Pulsar **Comprimir a ZIP**.
4. Descargar el archivo generado.

### API

#### Comprimir archivos

`POST /api/files/compress`

- `Content-Type: multipart/form-data`
- Campo `files`: uno o varios archivos

Respuesta `201 Created`:

```json
{
  "id": "c2220009-9286-4859-8fbd-77bae307e895",
  "filename": "c2220009-9286-4859-8fbd-77bae307e895.zip",
  "sizeBytes": 166
}
```

Cabecera `Location: /api/files/{id}`.

#### Descargar el ZIP

`GET /api/files/{id}`

- `Content-Type: application/zip`
- `Content-Disposition: attachment`

#### Errores

Cuerpo: `{ "error": "mensaje" }`.

| Situación                         | HTTP |
|-----------------------------------|------|
| Petición sin archivos o con ficheros vacíos | 400 |
| Identificador inexistente o no válido       | 404 |
| Tamaño por encima del límite configurado    | 413 |

Ejemplo:

```powershell
curl -F "files=@.\informe.pdf" -F "files=@.\anexo.csv" http://localhost:8080/api/files/compress
curl -O -J http://localhost:8080/api/files/{id}
```

## Arquitectura

```
Cliente (UI o HTTP) → FileController → CompressionService → StorageService → disco
```

| Capa        | Ubicación                         | Responsabilidad                                      |
|-------------|-----------------------------------|------------------------------------------------------|
| HTTP        | `controller`                      | Rutas, multipart y descarga                          |
| Dominio     | `service.CompressionService`      | Validación y generación del ZIP                      |
| Persistencia| `service.StorageService`          | Almacenamiento local identificado por UUID           |
| Errores     | `exception`                       | Excepciones de negocio y respuesta JSON uniforme     |
| Contratos   | `dto`                             | Cuerpos de éxito y error                             |
| Presentación| `src/main/resources/static`       | HTML, CSS y JavaScript servidos por Spring           |

La compresión se realiza con `java.util.zip`. El identificador del ZIP es la clave de acceso; no hay capa de base de datos.

### Puntos de extensión

| Cambio                         | Dónde                                             |
|--------------------------------|---------------------------------------------------|
| Límites de tamaño              | `application.properties` y `static/js/app.js`     |
| Reglas de nombre o entradas ZIP| `CompressionService`                              |
| Estrategia de almacenamiento   | `StorageService`                                  |
| Mensajes y códigos HTTP        | `GlobalExceptionHandler` y excepciones de negocio |
| Interfaz                       | `static/index.html`, `css/app.css`, `js/app.js`   |

Los límites de la UI deben mantenerse alineados con `spring.servlet.multipart.*`.

## Configuración

`src/main/resources/application.properties`

| Propiedad                                     | Predeterminado | Descripción                          |
|-----------------------------------------------|----------------|--------------------------------------|
| `spring.servlet.multipart.max-file-size`      | `10MB`         | Tamaño máximo por archivo            |
| `spring.servlet.multipart.max-request-size`   | `50MB`         | Tamaño máximo por petición           |
| `app.storage.directory`                       | `./storage`    | Directorio de los ZIP                |

En los tests, `app.storage.directory` se sustituye por un directorio temporal (`@TempDir`).

## Estructura del repositorio

```
src/main/java/org/example/file_compressor/
  FileCompressorApplication.java
  controller/FileController.java
  service/CompressionService.java
  service/StorageService.java
  dto/
  exception/
src/main/resources/
  application.properties
  static/
src/test/java/
```

## Tests

```powershell
.\mvnw.cmd test
```

`FileControllerTest` cubre el flujo de compresión y descarga (incluido el contenido del ZIP), peticiones inválidas, identificadores desconocidos y la disponibilidad de la interfaz en `/`.

El módulo de pruebas HTTP en Spring Boot 4 es `spring-boot-starter-webmvc-test`. `@AutoConfigureMockMvc` pertenece al paquete `org.springframework.boot.webmvc.test.autoconfigure`.

## Limitaciones actuales

- Almacenamiento en disco local; no hay caducidad ni borrado automático de ZIP.
- Sin autenticación ni autorización.
- La API comprime; no descomprime.
- No hay perfil de despliegue empaquetado (Docker, CI).

Las ampliaciones de persistencia deben ir en `StorageService`; las de formato ZIP, en `CompressionService`.
