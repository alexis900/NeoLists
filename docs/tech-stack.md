# Stack tecnológico

## Resumen

| Capa | Elección | Alternativa evaluada | Motivo |
|---|---|---|---|
| Lenguaje Android | Kotlin 2.x + Coroutines/Flow | Flutter / React Native | Rendimiento nativo, Material 3 de primera clase, integración con WorkManager y Keystore |
| UI Android | Jetpack Compose + Material 3 | Vistas XML / port de NeoUI | Requisito explícito de Material 3; layouts adaptativos y estado izado |
| Base local | Room (SQLite) | SQLDelight | `Flow` reactivo, `@Transaction` para el outbox, comprobación de SQL en compilación |
| Red | OkHttp + Retrofit + kotlinx.serialization | Ktor Client | `Authenticator` maduro para refrescar el 401 una sola vez, HTTP/2 y pinning |
| Trabajo en segundo plano | WorkManager + HiltWorker | JobScheduler / servicio en primer plano | Restricciones de red, supervivencia a Doze y backoff exponencial |
| Inyección de dependencias | Hilt | Koin | Grafo verificado en compilación, `@HiltViewModel` y `@HiltWorker` nativos |
| Criptografía de tokens | DataStore + Google Tink (Keystore) | `EncryptedSharedPreferences` | `security-crypto` está descontinuado; Tink + Keystore es el patrón vigente |
| Lenguaje backend | Rust (edition 2021/2024) | Kotlin (Ktor) / TypeScript | Coherencia con los servicios Neo, poca memoria y seguridad de tipos |
| Framework backend | Axum + Tower | Actix-web / Rocket | Extractores ergonómicos, middleware componible y estándar del ecosistema |
| Base de datos | PostgreSQL 16+ | SQLite en servidor / MySQL | Transacciones ACID, índices parciales, bloqueos y JSONB para el ledger |
| Persistencia | SQLx | Diesel / SeaORM | SQL explícito, migraciones forward-only y sin ORM pesado |
| Hash de contraseñas | Argon2id (`argon2`) | bcrypt / scrypt | Estándar OWASP con memoria dura |
| Identificadores | UUIDv7 | UUIDv4 / BIGINT autoincremental | Generación offline sin colisiones y buena localidad de índice |

## Alternativas y costes aceptados

### Backend Rust frente a Kotlin/Ktor

Ktor permitiría compartir DTOs con Kotlin Multiplatform, pero el ecosistema Neo ya usa
Rust + Axum + SQLx + PostgreSQL y un binario consume ~15–30 MB frente a 150+ MB de JVM. El coste es
mantener dos lenguajes; se compensa con un contrato JSON pequeño y verificado en ambos lados.

### Room frente a SQLDelight

Room se integra con Hilt, con `@Transaction` para el outbox y con `MigrationTestHelper`. Es
exclusivo de Android: si algún día hay escritorio o iOS con KMP, `core:database` habría que
migrarlo, pero queda aislado tras las interfaces de repositorio de `core:data`.

### Retrofit/OkHttp frente a Ktor Client

El `Authenticator` de OkHttp con refresco sincronizado es el patrón más probado para varias
peticiones concurrentes que reciben 401 a mitad de sync. El coste es la generación por anotaciones
del proxy de Retrofit, mínimo con el conversor de kotlinx.serialization.

### UUIDv7 generados en cliente

Crear una lista y cinco ítems sin conexión exige que `list_item.list_id` apunte ya a un id estable.
Con ids temporales habría que reescribir claves foráneas tras el primer push. UUIDv7 evita el
remapeo y mantiene buena localidad de inserción. Coste: 16 bytes por clave en lugar de 8,
irrelevante a escala doméstica.

### Delta pull con cursor frente a snapshot completo

Descargar el workspace entero en cada sync gasta batería y datos a medida que crece el histórico. El
cursor `server_seq` trae solo lo cambiado, incluidos tombstones. Coste: borrado lógico y retención de
tombstones (90 días); un cliente más antiguo recibe `full_resync_required`.

## Versiones de referencia

| Elemento | Versión |
|---|---|
| Rust | toolchain del repositorio; edición 2024 |
| PostgreSQL | 16+ (CI usa 16) |
| JDK / Gradle | 17 / 9.3.1 (AGP 9.1.1, Kotlin 2.2.10) |
| Android SDK | `compileSdk 37`, `targetSdk 37`, `minSdk 26` |
| Node/pnpm | no aplica: no hay cliente web |
