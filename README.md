# File Compressor

Servicio web para empaquetar uno o varios archivos en un ZIP y descargarlo. Conserva el contenido original de cada fichero: no recodifica imágenes ni aplica compresión específica por tipo.

Ofrece una interfaz en el navegador y una API REST. Los ZIP se guardan en disco local, se listan, se consultan, se borran y caducan a las 24 horas.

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

El servicio queda en [http://localhost:8080/](http://localhost:8080/). Puerto alternativo:

```powershell
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.arguments=--server.port=8081"
```

La interfaz se sirve en `/`. Los ZIP se escriben en `./storage` (fuera del control de versiones).

## Uso

### Interfaz

1. Abrir [http://localhost:8080/](http://localhost:8080/).
2. Arrastrar o seleccionar los archivos (hasta 10 MB por archivo y 50 MB por petición).
3. Indicar el nombre del ZIP si no sirve el sugerido.
4. Pulsar **Comprimir a ZIP**.
5. Ver el contenido, descargar, borrar o dejar que caduque (24 h por defecto).

### API

#### Comprimir

`POST /api/files/compress`

- `Content-Type: multipart/form-data`
- Campo `files`: uno o varios archivos
- Campo `filename` (opcional): nombre de descarga. Si falta, se usa `{id}.zip`. Solo letras, números, espacios, puntos y guiones; se añade `.zip` si no está.

Respuesta `201 Created`:

```json
{
  "id": "c2220009-9286-4859-8fbd-77bae307e895",
  "filename": "informe.zip",
  "sizeBytes": 166,
  "createdAt": "2026-09-11T08:00:00Z",
  "expiresAt": "2026-09-12T08:00:00Z"
}
```

Cabecera `Location: /api/files/{id}`.

#### Descargar

`GET /api/files/{id}`

- `Content-Type: application/zip`
- `Content-Disposition: attachment` con el nombre de descarga (`filename` y `filename*`)
- En disco el fichero sigue siendo `{id}.zip`
- `410 Gone` si el ZIP ha caducado

#### Contenido

`GET /api/files/{id}/entries`

```json
{
  "id": "c2220009-9286-4859-8fbd-77bae307e895",
  "filename": "informe.zip",
  "entries": [
    { "name": "informe.pdf", "sizeBytes": 12040 },
    { "name": "anexo.csv", "sizeBytes": 832 }
  ]
}
```

`404` si no existe; `410` si ha caducado.

#### Listar vigentes

`GET /api/files`

Solo incluye archivos cuya caducidad aún no ha llegado, del más reciente al más antiguo.

#### Borrar

`DELETE /api/files/{id}` → `204 No Content`

También elimina un ZIP ya caducado. `404` si el identificador no existe.

#### Errores

Cuerpo: `{ "error": "mensaje" }`.

| Situación                                                    | HTTP |
|--------------------------------------------------------------|------|
| Petición sin archivos, ficheros vacíos o nombre de ZIP no válido | 400 |
| Identificador inexistente o no válido                        | 404 |
| ZIP caducado                                                 | 410 |
| Tamaño por encima del límite configurado                     | 413 |

```powershell
curl -F "files=@.\informe.pdf" -F "files=@.\anexo.csv" -F "filename=expediente.zip" http://localhost:8080/api/files/compress
curl -O -J http://localhost:8080/api/files/{id}
curl http://localhost:8080/api/files/{id}/entries
curl http://localhost:8080/api/files
curl -X DELETE http://localhost:8080/api/files/{id}
```

## Almacenamiento

Cada archivo es el par `{uuid}.zip` + `{uuid}.json` en `app.storage.directory`. El UUID es la clave de acceso; el `filename` del JSON es solo el nombre de descarga.

El sidecar JSON se escribe a mano. El nombre de descarga no admite comillas ni barras, de modo que no hace falta un serializador en disco. Jackson 3 viaja con `spring-boot-starter-webmvc` y se usa en HTTP, no en el inventario.

Un job (`ExpiredArchiveCleanupJob`) borra los caducados cada `app.storage.cleanup-interval`. Hasta que corre, un ZIP vencido sigue en disco: el listado lo omite y la descarga responde 410.

## Arquitectura

```
Cliente (UI o HTTP) → FileController → CompressionService / StorageService → disco
```

| Capa         | Paquete                         | Responsabilidad |
|--------------|---------------------------------|-----------------|
| HTTP         | `controller`                    | Rutas, multipart y cabeceras. Sin reglas de negocio. |
| ZIP          | `service.CompressionService`    | Validación de subida, empaquetado y lectura de entradas. |
| Persistencia | `service.StorageService`        | Disco, metadatos, caducidad y borrado. |
| Limpieza     | `service.ExpiredArchiveCleanupJob` | Borrado periódico de caducados. |
| Errores      | `exception`                     | Excepciones de dominio → JSON `{ "error": "..." }`. |
| Contratos    | `dto`                           | Cuerpos de éxito y error. |
| Presentación | `src/main/resources/static`     | HTML, CSS y JS servidos por Spring. |

Los límites de tamaño de la UI (`static/js/app.js`) deben coincidir con `spring.servlet.multipart.*`. El servidor vuelve a aplicarlos.

## Configuración

`src/main/resources/application.properties`

| Propiedad                                  | Predeterminado | Descripción                        |
|--------------------------------------------|----------------|------------------------------------|
| `spring.servlet.multipart.max-file-size`   | `10MB`         | Tamaño máximo por archivo          |
| `spring.servlet.multipart.max-request-size`| `50MB`         | Tamaño máximo por petición         |
| `app.storage.directory`                    | `./storage`    | Directorio de ZIP y metadatos JSON |
| `app.storage.ttl`                          | `24h`          | Vida útil desde la creación        |
| `app.storage.cleanup-interval`             | `15m`          | Intervalo del borrado de caducados |

## Tests

```powershell
.\mvnw.cmd test
```

`FileControllerTest` cubre el API (compresión, nombre de descarga, contenido, listado, borrado, 400/404/410) y que `/` sirve la interfaz. El almacenamiento de test es un directorio temporal; la limpieza programada está desactivada.

En Spring Boot 4 el starter de prueba HTTP es `spring-boot-starter-webmvc-test`. `@AutoConfigureMockMvc` está en `org.springframework.boot.webmvc.test.autoconfigure`.

## Alcance actual

- Disco local, sin autenticación.
- Empaqueta; no descomprime.
- Sin imagen de despliegue empaquetada (Docker, CI).
