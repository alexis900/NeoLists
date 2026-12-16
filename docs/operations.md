# Operación

## Estado

| Elemento | Valor |
|---|---|
| Backend | `0.32.0`, binario `neolist-server` |
| Base de datos | PostgreSQL 16+; migraciones embebidas y aplicadas al arrancar |
| Proxy | Caddy global del homelab; TLS con CA interna |
| Host | `neolist.home.arpa` (fallback `https://10.0.1.10/neolist`) |
| Registro | `registration_mode = open \| invite_only`; con `auth_mode = neoid` no existe |
| Credenciales | `auth_mode = both \| local \| neoid` (por defecto `both`) |
| Correo | Gateway de NeoID, opcional y best effort |

## Despliegue

Requisitos: Docker con Compose (PostgreSQL 16 lo levanta el propio compose) y un proxy con TLS.

1. Variables en `backend/.env`:

   ```bash
   NEOLIST_PORT=8082
   NEOLIST_JWT_SECRET=<48 bytes aleatorios>   # obligatorio, 32+ caracteres
   NEOLIST_AUTH_MODE=neoid
   NEOLIST_NEODID_ISSUER=https://neoid.home.arpa
   NEOLIST_NEODID_CLIENT_ID=neolist
   NEOLIST_NEODID_REDIRECT_URI=http://127.0.0.1:53682/callback
   NEOLIST_NEODID_SCOPES=openid profile email
   NEOLIST_CA_CERT_FILE=/run/secrets/homelab_ca
   NEOLIST_CA_CERT_PATH=/home/amartinper/cert_generator/myCA/ca.crt
   NEOLIST_ADMIN_TOKEN=<32+ bytes aleatorios>   # habilita /admin
   POSTGRES_PASSWORD=<contraseña aleatoria del admin de la BD>
   NEOLIST_APP_PASSWORD=<contraseña aleatoria del rol de la app>
   NEOLIST_BIND_IP=10.0.1.10                    # 127.0.0.1 si no hay proxy en otro contenedor
   NEOLIST_TRUSTED_PROXIES=172.19.0.0/16,127.0.0.1/32
   NEOLIST_METRICS_TOKEN=<opcional; sin él /metrics da 404>
   ```

   Genera los secretos con `openssl rand -base64 48` y `openssl rand -hex 32`. El servidor **no
   arranca** sin el JWT, sin `[admin] token`/`NEOLIST_ADMIN_TOKEN` de 32+ caracteres o con un
   `NEOLIST_AUTH_MODE`/`NEOLIST_REGISTRATION_MODE` desconocido. Sin `NEOLIST_ADMIN_TOKEN` el panel
   `/admin` responde `404`. El panel se sirve en `/admin` (por ejemplo
   `https://10.0.1.10/neolist/admin`) y usa una cookie `HttpOnly`/`Secure`/`SameSite=Strict` de 12 h.
   `NEOLIST_TRUSTED_PROXIES` debe contener solo la red del proxy (Caddy); si se deja vacío se ignora
   `X-Forwarded-For` y todos los clientes comparten la IP del proxy. El contenedor de la app corre
   como usuario no root y PostgreSQL crea `neolist_app` (`LOGIN NOSUPERUSER NOCREATEDB
   NOCREATEROLE`) dueño de la base y del esquema; solo `neolist` (bootstrap del contenedor, sin
   uso por la app) conserva el rol de administración. En volúmenes existentes hay que crear
   `neolist_app`, transferirle la base/esquema/tablas/secuencias y cambiar la URL de la app a
   `postgres://neolist_app:<NEOLIST_APP_PASSWORD>@postgres:5432/neolist`.

2. Arrancar; las migraciones se aplican solas al inicio:

   ```bash
   cd backend
   docker compose up -d --build
   ```

3. Comprobar:

   ```bash
   curl -fsk https://10.0.1.10/neolist/healthz
   curl -fsk https://10.0.1.10/neolist/readyz
   curl -sk  https://10.0.1.10/neolist/v1/meta
   ```

   En los logs debe aparecer `tombstone compaction scheduled` con la retención configurada.

4. Proxy. Con subpath, `handle_path` quita el prefijo antes de reenviar; con host propio, un vhost
   normal:

   ```caddyfile
   neolist.home.arpa {
       encode gzip
       reverse_proxy 10.0.1.10:8082
       tls /etc/caddy/ssl/neolist/neolist.crt /etc/caddy/ssl/neolist/neolist.key
   }
   ```

   ```caddyfile
   :443 {
       handle_path /neolist/* {
           reverse_proxy 10.0.1.10:8082
       }
   }
   ```

5. TLS con CA interna: Caddy sirve el certificado del homelab y NeoList valida a NeoID con la CA
   montada como secreto (`NEOLIST_CA_CERT_FILE`). Con un certificado público por DNS-01, el proxy no
   necesita la CA, pero NeoList seguirá necesitándola si el issuer es `.home.arpa`.

Variables de operación:

| Variable | Por defecto | Efecto |
|---|---|---|
| `NEOLIST_TOMBSTONE_RETENTION_DAYS` | 90 | Días que se conservan los borrados antes de compactar |
| `POSTGRES_PASSWORD` | — | Obligatoria en `backend/.env`; contraseña del rol bootstrap `neolist` |
| `NEOLIST_APP_PASSWORD` | — | Obligatoria en `backend/.env`; contraseña del rol de aplicación `neolist_app` |
| `NEOLIST_BIND_IP` | `127.0.0.1` | Interfaz del host donde se publica el puerto; usar la LAN solo detrás de Caddy/firewall |
| `NEOLIST_TRUSTED_PROXIES` | vacío | Redes CIDR cuyo `X-Forwarded-For` se acepta (p. ej. red de Caddy) |
| `NEOLIST_ADMIN_TOKEN` (o `_FILE`) | vacío | Secreto del panel web `/admin`; vacío lo desactiva |
| `NEOLIST_METRICS_TOKEN` | vacío | Bearer de `/metrics`; vacío desactiva el endpoint (`404`) |
| `NEOLIST_HELP_DIR` | `/usr/local/share/neolist/help` en Docker | Directorio con `es.md` y `en.md` servidos en `GET /v1/help`; en compose se monta `backend/help/` para editar la ayuda sin reconstruir ni reinstalar la app |
| `NEOLIST_COMPACTION_INTERVAL_HOURS` | 6 | Frecuencia del barrido de tombstones |
| `NEOLIST_ALLOW_INSECURE_JWT_SECRET` | — | Acepta el secreto de desarrollo; solo para pruebas locales |

## Copias de seguridad

Backups diarios a las 03:15 (NeoList) y 03:25 (NeoID) en `/home/amartinper/backups/`, con retención
de 14 días:

```bash
# NeoList
cd backend
BACKUP_DIR=/home/amartinper/backups/neolist ./scripts/backup.sh

# NeoID
cd /home/amartinper/NeoID
COMPOSE_PROJECT_NAME=neoid-local \
COMPOSE_FILE=compose.yaml:deploy/compose.lan.yaml \
BACKUP_DIR=/home/amartinper/backups/neoid ALLOW_UNENCRYPTED=1 \
  ./scripts/backup.sh
```

Los dumps son `pg_dump -Fc` con `sha256`. El simulacro de restauración crea una base desechable,
restaura el dump y comprueba que hay usuarios, espacios, tareas y listas; NeoID además verifica las
filas cifradas con la master key actual:

```bash
cd backend
NEOLIST_RESTORE_ALLOW=1 ./scripts/restore-verify.sh /ruta/neolist-....dump
```

Los scripts no cifran los dumps: el directorio queda en 0700 y los ficheros en 0600. Para cifrado,
añade `BACKUP_AGE_RECIPIENT` en NeoID o cifra el directorio con la herramienta del operador.

## CA interna

`neoid.home.arpa` usa la CA del homelab. NeoList la monta como secreto de Compose y la usa para el
cliente OIDC y el gateway de correo:

```yaml
secrets:
  homelab_ca:
    file: ${NEOLIST_CA_CERT_PATH:-/dev/null}
```

```bash
NEOLIST_CA_CERT_FILE=/run/secrets/homelab_ca
NEOLIST_CA_CERT_PATH=/home/amartinper/cert_generator/myCA/ca.crt
NEOLIST_NEODID_INSECURE_TLS=false
NEOLIST_MAIL_GATEWAY_INSECURE_TLS=false
```

Con esto no hace falta desactivar la validación TLS. Si se emite un certificado público por DNS-01,
basta con quitar el secreto y las variables de CA.

## Modo de autenticación

`NEOLIST_AUTH_MODE` decide qué credenciales acepta el servidor. NeoList emite siempre sus propios
tokens; el modo solo cambia cómo se identifica la persona.

| Valor | Efecto |
|---|---|
| `both` (por defecto) | Contraseña local y NeoID |
| `local` | Solo contraseña; `/auth/neoid/exchange` responde `403` |
| `neoid` | Solo NeoID; `/auth/login` y `/auth/register` responden `403 LOCAL_AUTH_DISABLED` |

Con `neoid`, `NEOLIST_NEODID_ISSUER` y `NEOLIST_NEODID_CLIENT_ID` son obligatorios: el servidor no
arranca sin ellos, porque nadie podría entrar. La app oculta el formulario y solo muestra "Continuar
con NeoID", leyendo `auth_providers` de `/v1/meta`.

El despliegue del homelab usa `neoid`; volver a `both` es cambiar la variable y recrear el contenedor.

## Rescate (break-glass)

Con `NEOLIST_AUTH_MODE=neoid` nadie entra sin NeoID: si el emisor no arranca, cambias el issuer o se
pierde el enlace, hay que abrir una puerta temporal. Todo esto se ejecuta desde el host, sin depender
de que la API responda.

1. Comprueba el emisor:

   ```bash
   curl -fsk https://neoid.home.arpa/readyz && echo ok
   ```

2. Abre el login local y recrea el servidor:

   ```bash
   cd backend
   sed -i 's/^NEOLIST_AUTH_MODE=.*/NEOLIST_AUTH_MODE=both/' .env
   docker compose up -d neolist-server
   ```

3. Si no recuerdas la contraseña, emite una nueva. La herramienta vive en la imagen y habla con
   PostgreSQL directamente, así que funciona aunque la API esté caída:

   ```bash
   docker exec neolist-neolist-server-1 neolist-admin list
   docker exec neolist-neolist-server-1 neolist-admin set-password alexandermpf77@gmail.com
   ```

   Imprime la contraseña una sola vez y guarda su hash Argon2id en `auth_identities`. No hay cambio
   de contraseña en la app: para rotarla, vuelve a ejecutar el comando.

4. Entra en la app con email y contraseña. El resto de la sesión y de los datos es idéntico al login
   con NeoID: NeoList emite siempre sus propios tokens.

5. Cuando NeoID vuelva, confirma que el login con NeoID funciona y cierra la puerta:

   ```bash
   sed -i 's/^NEOLIST_AUTH_MODE=.*/NEOLIST_AUTH_MODE=neoid/' .env
   docker compose up -d neolist-server
   ```

Una cuenta con `status = disabled` no puede recibir contraseña; reactívala antes con
`UPDATE users SET status = 'active' WHERE email = '...'`.

## Gateway de correo

NeoList solo envía invitaciones cuando están configurados `NEOLIST_MAIL_GATEWAY_URL` y
`NEOLIST_MAIL_GATEWAY_TOKEN` (o `_FILE`). El gateway vive en NeoID
(`NEOID_EMAIL_GATEWAY_TOKEN` / `NEOID_EMAIL_GATEWAY_TOKENS`) y aplica plantillas, límite por servicio
y auditoría. Si falla, la invitación sigue válida y la app muestra el código.

## Diagnóstico

| Señal | Dónde |
|---|---|
| Liveness y readiness | `GET /healthz`, `GET /readyz` |
| Versión y proveedores | `GET /v1/meta` |
| Estado de sync | Píldora de la barra superior y **Spaces → About** |
| Logs | `tracing` del binario; sin tokens ni PII |
| Límites | `429 RATE_LIMITED` con `Retry-After` en login, registro, exchange, refresh, invitaciones, push/pull, SSE y avatares |
| Métricas | `GET /metrics` (Prometheus) solo con `NEOLIST_METRICS_TOKEN`; sin él responde `404` |
| Salud del contenedor | `healthcheck` de Compose contra `/readyz` cada 30 s |

## Pendiente

- Nada bloqueante; la siguiente parada es producto (exportación, widget) y decidir SQLCipher.
- Guía de despliegue con Compose y Caddy para el backend.
- Prueba de restauración documentada como puerta de release.
