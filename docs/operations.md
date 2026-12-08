# Operación

## Copias de seguridad

Backups diarios a las 03:15 (NeoList) y 03:25 (NeoID) en
`/home/amartinper/backups/`, con retención de 14 días:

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

Los dumps son `pg_dump -Fc` con `sha256`. El simulacro de restauración crea
una base desechable, restaura el dump y comprueba que hay usuarios, espacios,
tareas y listas; NeoID además verifica las filas cifradas con la master key
actual:

```bash
# NeoList
cd backend
NEOLIST_RESTORE_ALLOW=1 ./scripts/restore-verify.sh /ruta/neolist-....dump

# NeoID
cd /home/amartinper/NeoID
COMPOSE_PROJECT_NAME=neoid-local \
COMPOSE_FILE=compose.yaml:deploy/compose.lan.yaml \
NEOID_RESTORE_ALLOW=1 NEOID_RESTORE_VERIFY=1 \
  ./scripts/restore-verify.sh /ruta/neoid-....dump
```

Los scripts no cifran los dumps: el directorio queda en 0700 y los ficheros
en 0600. Para cifrado, añade `BACKUP_AGE_RECIPIENT` en NeoID o cifra el
directorio con la herramienta que use el operador.

## CA interna

`neoid.home.arpa` usa la CA del homelab. NeoList la monta como secreto de
Compose y la usa para el cliente OIDC y el gateway de correo:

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

Con esto no hace falta desactivar la validación TLS. Si algún día se emite un
certificado público por DNS-01, basta con quitar el secreto y las variables
de CA.

## Gateway de correo

NeoList solo envía invitaciones cuando están configurados
`NEOLIST_MAIL_GATEWAY_URL` y `NEOLIST_MAIL_GATEWAY_TOKEN` (o `_FILE`). El
gateway vive en NeoID (`NEOID_EMAIL_GATEWAY_TOKEN` o
`NEOID_EMAIL_GATEWAY_TOKENS`) y aplica plantillas, límite por servicio y
auditoría. Si el gateway falla, la invitación sigue válida y la app muestra el
código.
