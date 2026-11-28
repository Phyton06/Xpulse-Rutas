# Esquema de datos de XPulse Rutas

Las migraciones SQL de `supabase/migrations/` son la fuente versionada del esquema remoto. Aplícalas en orden numérico; no dependas de documentos locales excluidos del repositorio.

La base usa `auth.users` para las cuentas y tablas normalizadas en `public`: `rutas`, `indicaciones`, `puntos_indicacion`, `recorridos` y `puntos_recorrido`. Solo `rutas` almacena `usuario_id`; las tablas hijas se vinculan a la ruta mediante claves foráneas y políticas RLS. `puntos_recorrido.instante_ms` conserva la hora de cada muestra GPS y admite nulos para recorridos históricos anteriores.

Las rutas y recorridos se guardan primero en el teléfono y se sincronizan con la cuenta mediante `leer_biblioteca()` y `guardar_biblioteca(jsonb)` cuando hay una sesión autenticada y conexión. Las migraciones preservan el aislamiento por propietario; no cambian el comportamiento offline local.

- [Crear la biblioteca inicial](../supabase/migrations/202611260001_user_library.sql)
- [Normalizar rutas y recorridos](../supabase/migrations/202611260002_normalizar_rutas_y_recorridos.sql)
- [Sincronización normalizada](../supabase/migrations/202611260003_sincronizacion_normalizada.sql)
- [Ajuste de la cuarta forma normal](../supabase/migrations/202611260004_cuarta_forma_normal.sql)
