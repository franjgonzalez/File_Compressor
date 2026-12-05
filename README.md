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
5. Elegir **Copiar enlace** o **Enviar por correo** (hasta 20 destinatarios; requiere Brevo configurado).
6. Opcional: contraseña (4–72 caracteres) y límite de descargas por persona (1–100, por defecto 5).
7. Pulsar **Crear envío**. En **Mis envíos** puedes copiar el enlace, ver el contenido, descargar o borrar. Solo este navegador guarda el token de propietario.

### Enlace compartido (destinatario)

Abrir `https://…/d/{id}` (o el enlace personal del correo, con `?t=…`).

- Si no hay contraseña, el envío se abre solo.
- Si hay contraseña, solo se pide esa contraseña.
- El correo solo se pide en envíos por email cuando se abre el enlace genérico sin el token personal.
- Cada descarga cuenta para ese destinatario (token en el navegador o del correo); al agotar el límite responde 429.

Quien solo tiene el enlace no puede borrar el envío.

### API

#### Comprimir

`POST /api/files/compress`

- `Content-Type: multipart/form-data`
- Campo `files`: uno o varios archivos
- Campo `filename` (opcional): nombre de descarga. Si falta, se usa `{id}.zip`.
- Campo `expiresIn` (opcional): duración ISO-8601 (`PT1H`, `P1D`, `P7D`…). Por defecto `app.storage.ttl`.
- Campo `shareMode`: `link` (por defecto) o `email`
- Campo `emails`: obligatorio si `shareMode=email` (lista o texto separado por comas)
- Campo `password` (opcional)
- Campo `maxDownloadsPerPerson` (opcional, por defecto 5; rango 1–100)

Respuesta `201 Created`:

```json
{
  "id": "c2220009-9286-4859-8fbd-77bae307e895",
  "filename": "informe.zip",
  "sizeBytes": 166,
  "createdAt": "2026-09-11T08:00:00Z",
  "expiresAt": "2026-09-12T08:00:00Z",
  "ownerToken": "…",
  "shareMode": "link",
  "passwordProtected": false,
  "maxDownloadsPerPerson": 5,
  "emailsSent": 0
}
```

`ownerToken` solo aparece aquí (hash en disco). Cabecera `Location: /api/files/{id}`.

#### Info pública

`GET /api/files/{id}/share-info` → nombre, tamaño, caducidad, si hay contraseña, modo y límite. Sin listar ficheros.

#### Acceso de destinatario

`POST /api/files/{id}/access` con JSON `{ "email", "password", "recipientToken" }` → `{ "recipientToken", "downloadsRemaining" }`.

- Modo `link`: el correo identifica (o crea) al destinatario.
- Modo `email`: solo correos invitados, o el `recipientToken` del enlace personal.
- Contraseña incorrecta → 401; no invitado → 403; límite agotado → 429.

#### Descargar / contenido

`GET /api/files/{id}` y `GET /api/files/{id}/entries` exigen:

- `X-Owner-Token` (remitente; sin límite de descargas), o
- `X-Recipient-Token` (destinatario; la descarga consume una unidad del límite)

`410` si caducó; `401`/`403`/`429` según el caso.

#### Página de descarga

`GET /d/{id}` → `download.html`. El cliente usa `share-info`, `access`, `entries` y la descarga.

#### Borrar

`DELETE /api/files/{id}` con `X-Owner-Token` → `204`. Sin token o token erróneo → `404`.

#### Errores

Cuerpo: `{ "error": "mensaje" }`.

| Situación | HTTP |
|-----------|------|
| Validación de subida, caducidad, correo, contraseña o límite | 400 |
| Contraseña incorrecta o falta desbloqueo | 401 |
| Destinatario no invitado / token de destinatario inválido | 403 |
| Id inexistente; token de propietario ausente o erróneo | 404 |
| ZIP caducado | 410 |
| Tamaño por encima del límite | 413 |
| Límite de descargas por persona agotado | 429 |

```powershell
curl -F "files=@.\informe.pdf" -F "filename=expediente.zip" -F "expiresIn=P3D" -F "shareMode=link" -F "maxDownloadsPerPerson=3" http://localhost:8080/api/files/compress
curl -H "Content-Type: application/json" -d "{\"email\":\"ana@ejemplo.com\"}" http://localhost:8080/api/files/{id}/access
curl -H "X-Recipient-Token: {recipientToken}" http://localhost:8080/api/files/{id}/entries
curl -O -J -H "X-Recipient-Token: {recipientToken}" http://localhost:8080/api/files/{id}
curl -X DELETE -H "X-Owner-Token: {ownerToken}" http://localhost:8080/api/files/{id}
```

## Almacenamiento

Cada envío es `{uuid}.zip` + `{uuid}.json` (+ `{uuid}.recipients.json`) en `app.storage.directory`. El UUID es el enlace público; `ownerTokenHash` autoriza el borrado; `passwordHash` (opcional) protege el acceso; los destinatarios y su contador de descargas viven en el fichero de recipients.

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
| `app.mail.enabled`                         | `false`        | Activa el envío (`shareMode=email`). Sin esto, la UI desactiva «Enviar por correo» |
| `app.mail.from`                            | _(vacío)_      | Remitente verificado en Brevo |
| `app.mail.api-key` / `BREVO_API_KEY`       | _(vacío)_      | API key HTTP de Brevo (obligatoria en Render free) |
| `app.public-base-url`                      | _(vacío)_      | Base absoluta de los enlaces en el correo; si falta, se deduce de la petición |
| `spring.mail.*`                            | Brevo SMTP     | Solo respaldo local; Render free bloquea 25/465/587 |
| `server.port`                              | `8080`         | Puerto HTTP. Render lo sustituye con `PORT` |
| `management.endpoints.web.exposure.include`| `health`       | Único endpoint de Actuator publicado: `GET /actuator/health` |
| `management.health.mail.enabled`           | `false`        | Evita que un SMTP caído tumbe el health check |

### Correo con Brevo (gratis)

No uses contraseñas de aplicación de Gmail. Este proyecto usa [Brevo](https://www.brevo.com/) (plan gratuito, unos 300 correos/día) con remitente verificado.

**Importante:** en [Render free](https://render.com/docs/free) el tráfico SMTP saliente (puertos 25, 465 y 587) está bloqueado. Hay que enviar por la [API HTTP de Brevo](https://developers.brevo.com/reference/send-transac-email) (`BREVO_API_KEY`), no por SMTP.

1. Crea una cuenta en [Brevo](https://www.brevo.com/).
2. En **Senders, domains & dedicated IPs** verifica el correo que usarás como remitente.
3. En **SMTP & API** → **API keys** genera una **API key** (no confundir con la SMTP key).
4. **En local:** copia [`application-local.properties.example`](src/main/resources/application-local.properties.example) a `src/main/resources/application-local.properties`, rellena `from` y `app.mail.api-key`, y arranca:

```powershell
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=local"
```

   Alternativa: variables de entorno (plantilla en [`.env.example`](.env.example)).

5. **En Render:** Environment →:

| Variable | Valor |
|----------|--------|
| `APP_MAIL_ENABLED` | `true` |
| `APP_MAIL_FROM` | el remitente verificado en Brevo |
| `APP_PUBLIC_BASE_URL` | `https://franjgonzalez.dev/file-compressor` |
| `BREVO_API_KEY` | la API key HTTP de Brevo |

Comprueba `GET /api/mail/status`: debe mostrar `"transport":"brevo-api"` y `"apiKeyConfigured":true`.

No subas `application-local.properties` ni la API/SMTP key al repositorio.

## Tests

```powershell
.\mvnw.cmd test
```

`FileControllerTest` cubre el API (compresión, caducidad pedida, nombre de descarga, contenido, token de propietario, borrado, 400/404/410), que `/` y `/d/{id}` sirven la interfaz y que `GET /actuator/health` responde `UP`. El almacenamiento de test es un directorio temporal; la limpieza programada está desactivada.

JaCoCo genera el informe HTML en `target/site/jacoco` al terminar `test`. No hay un umbral que falle el build: el informe es el artefacto que publica el workflow.

En Spring Boot 4 el starter de prueba HTTP es `spring-boot-starter-webmvc-test`. `@AutoConfigureMockMvc` está en `org.springframework.boot.webmvc.test.autoconfigure`.

## Demo público

La demo corre en un Web Service gratuito de Render. La URL pública es `https://franjgonzalez.dev/file-compressor`: Cloudflare reenvía ese prefijo al servicio y `PublicPrefixForwardFilter` lo recorta. La URL directa de Render sigue respondiendo.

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
- Destinatarios identificados por correo (modo enlace) o por token personal (modo email).
- Contraseña opcional y límite de descargas por persona.
- Envío por correo opcional con Brevo API (`app.mail.enabled` + `BREVO_API_KEY`); sin configurarlo solo funciona el modo enlace.
- Empaqueta; no descomprime.
- Caducidad elegida por el remitente (5 minutos–7 días); enlace público en `/d/{id}`.
- La demo pública usa el disco efímero del contenedor. No hay base de datos ni volumen persistente.
