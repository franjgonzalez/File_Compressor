# File Compressor

[![CI](https://github.com/franjgonzalez/File_Compressor/actions/workflows/ci.yml/badge.svg)](https://github.com/franjgonzalez/File_Compressor/actions/workflows/ci.yml)

Servicio web para empaquetar uno o varios archivos en un ZIP y compartir un enlace de descarga que caduca cuando el remitente decida. Conserva el contenido original de cada fichero: no recodifica imágenes ni aplica compresión específica por tipo.

Ofrece una interfaz en el navegador y una API REST. Los ZIP se guardan en disco local. No hay listado global: el UUID es el enlace público y solo el navegador que subió el envío (con un token de propietario) puede borrarlo.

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

La interfaz se sirve en `/`. La página pública de un envío es `/d/{id}`. Los ZIP se escriben en `./storage` (fuera del control de versiones).

## Uso

### Interfaz (remitente)

1. Abrir [http://localhost:8080/](http://localhost:8080/).
2. Arrastrar o seleccionar los archivos (hasta 10 MB por archivo y 50 MB por petición).
3. Indicar el nombre del ZIP si no sirve el sugerido.
4. Elegir la caducidad: 1 hora, 1 día (por defecto), 3 días, 7 días o una fecha y hora personalizada (entre 5 minutos y 7 días).
5. Pulsar **Comprimir a ZIP**.
6. En **Mis envíos**, copiar el enlace `/d/{id}` y enviarlo. Solo este navegador guarda el token para borrar.

### Enlace compartido (destinatario)

Abrir `https://…/d/{id}`. La página muestra el nombre del envío, el tamaño, cuándo caduca, la lista de ficheros y un botón de descarga. No hace falta token: quien solo tiene el enlace no puede borrar.

### API

#### Comprimir

`POST /api/files/compress`

- `Content-Type: multipart/form-data`
- Campo `files`: uno o varios archivos
- Campo `filename` (opcional): nombre de descarga. Si falta, se usa `{id}.zip`. Solo letras, números, espacios, puntos y guiones; se añade `.zip` si no está.
- Campo `expiresIn` (opcional): duración ISO-8601 (`PT1H`, `P1D`, `P7D`, `PT5400S`…). Si falta, se usa `app.storage.ttl` (24 h). Debe estar entre `app.storage.min-ttl` y `app.storage.max-ttl`.

Respuesta `201 Created`:

```json
{
  "id": "c2220009-9286-4859-8fbd-77bae307e895",
  "filename": "informe.zip",
  "sizeBytes": 166,
  "createdAt": "2026-09-11T08:00:00Z",
  "expiresAt": "2026-09-12T08:00:00Z",
  "ownerToken": "…"
}
```

`ownerToken` solo aparece en esta respuesta. En disco se guarda su hash SHA-256. Cabecera `Location: /api/files/{id}`.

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
  "sizeBytes": 166,
  "expiresAt": "2026-09-12T08:00:00Z",
  "entries": [
    { "name": "informe.pdf", "sizeBytes": 12040 },
    { "name": "anexo.csv", "sizeBytes": 832 }
  ]
}
```

`404` si no existe; `410` si ha caducado. La página `/d/{id}` usa este endpoint.

#### Página de descarga

`GET /d/{id}` → sirve `download.html`. El estado del envío lo resuelve el cliente con el API.

#### Borrar

`DELETE /api/files/{id}` con cabecera `X-Owner-Token: {ownerToken}` → `204 No Content`

También elimina un ZIP ya caducado. `404` si el identificador no existe, falta el token o no coincide (misma respuesta para no filtrar información).

No hay `GET /api/files`: no hay listado global de envíos.

#### Errores

Cuerpo: `{ "error": "mensaje" }`.

| Situación                                                              | HTTP |
|------------------------------------------------------------------------|------|
| Petición sin archivos, ficheros vacíos, nombre de ZIP o `expiresIn` no válido | 400 |
| Identificador inexistente o no válido; token de propietario ausente o erróneo | 404 |
| ZIP caducado                                                           | 410 |
| Tamaño por encima del límite configurado                               | 413 |

```powershell
curl -F "files=@.\informe.pdf" -F "files=@.\anexo.csv" -F "filename=expediente.zip" -F "expiresIn=P3D" http://localhost:8080/api/files/compress
curl -O -J http://localhost:8080/api/files/{id}
curl http://localhost:8080/api/files/{id}/entries
curl -X DELETE -H "X-Owner-Token: {ownerToken}" http://localhost:8080/api/files/{id}
```

## Almacenamiento

Cada archivo es el par `{uuid}.zip` + `{uuid}.json` en `app.storage.directory`. El UUID es la clave pública del enlace; el `filename` del JSON es solo el nombre de descarga; `ownerTokenHash` autoriza el borrado.

El sidecar JSON se escribe a mano. El nombre de descarga no admite comillas ni barras, de modo que no hace falta un serializador en disco. Jackson 3 viaja con `spring-boot-starter-webmvc` y se usa en HTTP, no en el inventario.

Un job (`ExpiredArchiveCleanupJob`) borra los caducados cada `app.storage.cleanup-interval`. Hasta que corre, un ZIP vencido sigue en disco: la descarga responde 410.

## Arquitectura

```
Cliente (UI o HTTP) → FileController / ShareController → CompressionService / StorageService → disco
```

| Capa         | Paquete                         | Responsabilidad |
|--------------|---------------------------------|-----------------|
| HTTP         | `controller`                    | Rutas, multipart, cabeceras y forward a la página de descarga. Sin reglas de negocio. |
| ZIP          | `service.CompressionService`    | Validación de subida, TTL pedido, empaquetado y lectura de entradas. |
| Persistencia | `service.StorageService`        | Disco, metadatos, hash del token, caducidad y borrado. |
| Limpieza     | `service.ExpiredArchiveCleanupJob` | Borrado periódico de caducados. |
| Errores      | `exception`                     | Excepciones de dominio → JSON `{ "error": "..." }`. |
| Contratos    | `dto`                           | Cuerpos de éxito y error. |
| Presentación | `src/main/resources/static`     | HTML, CSS y JS servidos por Spring (`index.html` remitente, `download.html` destinatario). |

Los límites de tamaño de la UI (`static/js/app.js`) deben coincidir con `spring.servlet.multipart.*`. El servidor vuelve a aplicarlos. Los límites de caducidad de la UI deben coincidir con `app.storage.min-ttl` / `max-ttl`.

## Configuración

`src/main/resources/application.properties`

| Propiedad                                  | Predeterminado | Descripción                        |
|--------------------------------------------|----------------|------------------------------------|
| `spring.servlet.multipart.max-file-size`   | `10MB`         | Tamaño máximo por archivo          |
| `spring.servlet.multipart.max-request-size`| `50MB`         | Tamaño máximo por petición         |
| `app.storage.directory`                    | `./storage`    | Directorio de ZIP y metadatos JSON. En Render: `/tmp/storage` |
| `app.storage.ttl`                          | `24h`          | Vida útil por defecto si no se envía `expiresIn` |
| `app.storage.min-ttl`                      | `5m`           | Caducidad mínima admitida en `expiresIn` |
| `app.storage.max-ttl`                      | `7d`           | Caducidad máxima admitida en `expiresIn` |
| `app.storage.cleanup-interval`             | `15m`          | Intervalo del borrado de caducados |
| `server.port`                              | `8080`         | Puerto HTTP. Render lo sustituye con `PORT` |
| `management.endpoints.web.exposure.include`| `health`       | Único endpoint de Actuator publicado: `GET /actuator/health` |

## Tests

```powershell
.\mvnw.cmd test
```

`FileControllerTest` cubre el API (compresión, caducidad pedida, nombre de descarga, contenido, token de propietario, borrado, 400/404/410), que `/` y `/d/{id}` sirven la interfaz y que `GET /actuator/health` responde `UP`. El almacenamiento de test es un directorio temporal; la limpieza programada está desactivada.

JaCoCo genera el informe HTML en `target/site/jacoco` al terminar `test`. No hay un umbral que falle el build: el informe es el artefacto que publica el workflow.

En Spring Boot 4 el starter de prueba HTTP es `spring-boot-starter-webmvc-test`. `@AutoConfigureMockMvc` está en `org.springframework.boot.webmvc.test.autoconfigure`.

## Demo público

La demo corre en un Web Service gratuito de Render. La URL es la que muestra el panel al crear el servicio; con el nombre `file-compressor` queda en `https://file-compressor.onrender.com` si ese subdominio está libre.

No es un SLA. El plan Free no pide tarjeta: si se agotan las horas o el ancho de banda incluidos y no hay método de pago, Render suspende el servicio. No añadas una tarjeta a la cuenta.

- Tras 15 minutos sin tráfico el proceso se duerme. La primera petición siguiente tarda alrededor de un minuto en despertarlo.
- 750 horas de instancia al mes. Con un solo servicio alcanza para el mes, porque el tiempo dormido no cuenta.
- El disco es efímero. Un ZIP desaparece al dormir, al reiniciar o al redesplegar, además de caducar según el TTL elegido.
- 512 MB de RAM y 0,1 CPU. La imagen arranca con un archivo CDS y un heap acotado para caber en ese límite.

### Pipeline

[`.github/workflows/ci.yml`](.github/workflows/ci.yml) es la única puerta de salida:

1. En cada pull request y en cada push a `main`, `./mvnw -B test`. El informe de Surefire y el HTML de JaCoCo quedan como artefacto del job.
2. Solo en un push a `main`, y solo si los tests pasan, Actions construye la imagen (el build de Maven ocurre en el runner, no en los 512 MB de Render) y la publica en `ghcr.io/franjgonzalez/file-compressor` con el SHA del commit y con `latest`.
3. Después hace `POST` al deploy hook. Render descarga `:latest` y sustituye la instancia. El health check es `GET /actuator/health`.

El hook es el secret `RENDER_DEPLOY_HOOK`. Si no está definido, la imagen sí se publica y el job de deploy termina en rojo: no hay un despliegue a medias.

### Puesta en marcha (una vez)

1. Haz push de estos archivos a `main` y espera a que Actions publique la imagen. Ese primer job acaba en rojo en el paso del hook, porque el secret todavía no existe.
2. En GitHub, abre el paquete `file-compressor` y márcalo como público. Si se queda privado, Render no puede descargarlo.
3. En Render, New → Blueprint sobre este repo (o un Web Service desde la imagen `ghcr.io/franjgonzalez/file-compressor:latest`), plan Free, sin tarjeta. El servicio queda descrito en [`render.yaml`](render.yaml).
4. Copia el deploy hook del servicio al secret `RENDER_DEPLOY_HOOK` del repositorio.
5. El siguiente push a `main` redespliega. Si la imagen ya está publicada y quieres el primer arranque sin esperar a otro commit, pulsa Manual Deploy en Render.

Si ese primer arranque no supera el health check, el ajuste está en el archivo CDS y en los flags de JVM del [`Dockerfile`](Dockerfile), no en cambiar de plataforma.

## Alcance actual

- Disco local, sin cuentas de usuario.
- El token de propietario vive en el `localStorage` del navegador que subió el envío.
- Empaqueta; no descomprime.
- Caducidad elegida por el remitente (5 minutos–7 días); enlace público en `/d/{id}`.
- La demo pública usa el disco efímero del contenedor. No hay base de datos ni volumen persistente.
