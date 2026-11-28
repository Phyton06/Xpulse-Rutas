-- Identificadores propios: solo rutas conoce al usuario; cada hijo conoce solo a su padre.
create table public.rutas_n (
 id uuid primary key default gen_random_uuid(),
 usuario_id uuid not null references auth.users(id) on delete cascade,
 clave_local text not null,
 nombre text not null,
 guardada boolean not null default false,
 favorita boolean not null default false,
 modificada_ms bigint not null default 0,
 unique(usuario_id,clave_local)
);
create table public.indicaciones_n (
 id uuid primary key default gen_random_uuid(),
 ruta_id uuid not null references public.rutas_n(id) on delete cascade,
 orden integer not null check(orden>=0),
 duracion_segundos double precision not null default 0,
 maniobra text not null default '', calle text not null default '', instruccion text not null default '',
 unique(ruta_id,orden)
);
create table public.puntos_indicacion_n (
 indicacion_id uuid not null references public.indicaciones_n(id) on delete cascade,
 orden integer not null check(orden>=0),
 latitud double precision not null check(latitud between -90 and 90),
 longitud double precision not null check(longitud between -180 and 180),
 primary key(indicacion_id,orden)
);
create table public.recorridos_n (
 id uuid primary key default gen_random_uuid(),
 ruta_id uuid not null references public.rutas_n(id) on delete cascade,
 inicio_ms bigint not null, fin_ms bigint not null,
 metros integer not null check(metros>=0),
 llego_destino boolean not null,
 tipo text not null check(tipo in ('libre','navegacion')),
 unique(ruta_id,inicio_ms)
);
create table public.puntos_recorrido_n (
 recorrido_id uuid not null references public.recorridos_n(id) on delete cascade,
 orden integer not null check(orden>=0),
 latitud double precision not null check(latitud between -90 and 90),
 longitud double precision not null check(longitud between -180 and 180),
 primary key(recorrido_id,orden)
);
-- Copia sin cambiar los datos ni sus relaciones.
insert into public.rutas_n(usuario_id,clave_local,nombre,guardada,favorita,modificada_ms)
select usuario_id,id,nombre,guardada,favorita,modificada_ms from public.rutas;
insert into public.indicaciones_n(ruta_id,orden,duracion_segundos,maniobra,calle,instruccion)
select n.id,i.orden,i.duracion_segundos,i.maniobra,i.calle,i.instruccion
from public.indicaciones i join public.rutas_n n on n.usuario_id=i.usuario_id and n.clave_local=i.ruta_id;
insert into public.puntos_indicacion_n(indicacion_id,orden,latitud,longitud)
select n.id,p.orden,p.latitud,p.longitud from public.puntos_indicacion p
join public.rutas_n r on r.usuario_id=p.usuario_id and r.clave_local=p.ruta_id
join public.indicaciones_n n on n.ruta_id=r.id and n.orden=p.indicacion_orden;
insert into public.recorridos_n(ruta_id,inicio_ms,fin_ms,metros,llego_destino,tipo)
select n.id,t.inicio_ms,t.fin_ms,t.metros,t.llego_destino,t.tipo
from public.recorridos t join public.rutas_n n on n.usuario_id=t.usuario_id and n.clave_local=t.ruta_id;
insert into public.puntos_recorrido_n(recorrido_id,orden,latitud,longitud)
select n.id,p.orden,p.latitud,p.longitud from public.puntos_recorrido p
join public.rutas_n r on r.usuario_id=p.usuario_id and r.clave_local=p.ruta_id
join public.recorridos_n n on n.ruta_id=r.id and n.inicio_ms=p.inicio_ms;
-- Una verificación dentro de la transacción evita perder filas durante el cambio.
do $$ begin
 if (select count(*) from public.rutas_n)<>(select count(*) from public.rutas)
 or (select count(*) from public.indicaciones_n)<>(select count(*) from public.indicaciones)
 or (select count(*) from public.puntos_indicacion_n)<>(select count(*) from public.puntos_indicacion)
 or (select count(*) from public.recorridos_n)<>(select count(*) from public.recorridos)
 or (select count(*) from public.puntos_recorrido_n)<>(select count(*) from public.puntos_recorrido)
 then raise exception 'La copia de datos no coincide'; end if;
end $$;
-- Respaldo reversible de las tablas anteriores fuera del esquema público.
create schema if not exists respaldo;
alter table public.puntos_recorrido set schema respaldo;
alter table public.puntos_indicacion set schema respaldo;
alter table public.recorridos set schema respaldo;
alter table public.indicaciones set schema respaldo;
alter table public.rutas set schema respaldo;
alter table public.rutas_n rename to rutas;
alter table public.indicaciones_n rename to indicaciones;
alter table public.puntos_indicacion_n rename to puntos_indicacion;
alter table public.recorridos_n rename to recorridos;
alter table public.puntos_recorrido_n rename to puntos_recorrido;
create index rutas_usuario_modificacion_n on public.rutas(usuario_id,modificada_ms desc);
create index recorridos_ruta_inicio_n on public.recorridos(ruta_id,inicio_ms desc);
-- Seguridad: la propiedad se resuelve recorriendo la relación con la ruta.
alter table public.rutas enable row level security;
alter table public.indicaciones enable row level security;
alter table public.puntos_indicacion enable row level security;
alter table public.recorridos enable row level security;
alter table public.puntos_recorrido enable row level security;
revoke all on public.rutas,public.indicaciones,public.puntos_indicacion,public.recorridos,public.puntos_recorrido from anon;
grant select,insert,update,delete on public.rutas,public.indicaciones,public.puntos_indicacion,public.recorridos,public.puntos_recorrido to authenticated;
create policy propietario on public.rutas for all to authenticated
 using(usuario_id=(select auth.uid())) with check(usuario_id=(select auth.uid()));
create policy propietario on public.indicaciones for all to authenticated
 using(exists(select 1 from public.rutas r where r.id=ruta_id and r.usuario_id=(select auth.uid())))
 with check(exists(select 1 from public.rutas r where r.id=ruta_id and r.usuario_id=(select auth.uid())));
create policy propietario on public.puntos_indicacion for all to authenticated
 using(exists(select 1 from public.indicaciones i join public.rutas r on r.id=i.ruta_id where i.id=indicacion_id and r.usuario_id=(select auth.uid())))
 with check(exists(select 1 from public.indicaciones i join public.rutas r on r.id=i.ruta_id where i.id=indicacion_id and r.usuario_id=(select auth.uid())));
create policy propietario on public.recorridos for all to authenticated
 using(exists(select 1 from public.rutas r where r.id=ruta_id and r.usuario_id=(select auth.uid())))
 with check(exists(select 1 from public.rutas r where r.id=ruta_id and r.usuario_id=(select auth.uid())));
create policy propietario on public.puntos_recorrido for all to authenticated
 using(exists(select 1 from public.recorridos t join public.rutas r on r.id=t.ruta_id where t.id=recorrido_id and r.usuario_id=(select auth.uid())))
 with check(exists(select 1 from public.recorridos t join public.rutas r on r.id=t.ruta_id where t.id=recorrido_id and r.usuario_id=(select auth.uid())));
-- La tabla original queda fuera de la API como respaldo temporal.
create schema if not exists respaldo;
alter table public.user_library set schema respaldo;
revoke all on schema respaldo from public,anon,authenticated;
revoke all on respaldo.user_library,respaldo.rutas,respaldo.indicaciones,respaldo.puntos_indicacion,respaldo.recorridos,respaldo.puntos_recorrido from anon,authenticated;
create or replace function public.leer_biblioteca()
returns jsonb language sql stable security invoker set search_path = '' as $$
select jsonb_build_object(
 'routes',coalesce((select jsonb_agg(jsonb_build_object(
  'id',r.clave_local,'title',r.nombre,'saved',r.guardada,'favorite',r.favorita,'modifiedAt',r.modificada_ms,
  'steps',coalesce((select jsonb_agg(jsonb_build_object(
   'duration',i.duracion_segundos,'maneuver',i.maniobra,'street',i.calle,'instruction',i.instruccion,
   'points',coalesce((select jsonb_agg(jsonb_build_array(p.latitud,p.longitud) order by p.orden)
    from public.puntos_indicacion p where p.indicacion_id=i.id),'[]'::jsonb)
  ) order by i.orden) from public.indicaciones i where i.ruta_id=r.id),'[]'::jsonb)
 ) order by r.modificada_ms,r.clave_local) from public.rutas r where r.usuario_id=(select auth.uid())),'[]'::jsonb),
 'trips',coalesce((select jsonb_agg(jsonb_build_object(
  'route',r.clave_local,'start',t.inicio_ms,'end',t.fin_ms,'meters',t.metros,'arrived',t.llego_destino,
  'track',coalesce((select jsonb_agg(jsonb_build_array(p.latitud,p.longitud) order by p.orden)
    from public.puntos_recorrido p where p.recorrido_id=t.id),'[]'::jsonb)
 ) order by t.inicio_ms) from public.recorridos t join public.rutas r on r.id=t.ruta_id
 where r.usuario_id=(select auth.uid())),'[]'::jsonb)
);
$$;
create or replace function public.guardar_biblioteca(datos jsonb)
returns void language plpgsql security invoker set search_path = '' as $$
declare uid uuid := (select auth.uid()); r jsonb; s jsonb; p jsonb; t jsonb;
 n integer; m integer; rid text; ruta_uuid uuid; indicacion_uuid uuid; recorrido_uuid uuid; inicio bigint;
begin
 if uid is null then raise exception 'Se necesita iniciar sesión'; end if;
 for r in select value from jsonb_array_elements(coalesce(datos->'routes','[]'::jsonb)) loop
  rid := r->>'id';
  insert into public.rutas(usuario_id,clave_local,nombre,guardada,favorita,modificada_ms)
  values(uid,rid,r->>'title',coalesce((r->>'saved')::boolean,false),coalesce((r->>'favorite')::boolean,false),coalesce((r->>'modifiedAt')::bigint,0))
  on conflict (usuario_id,clave_local) do update set nombre=excluded.nombre,guardada=excluded.guardada,
   favorita=excluded.favorita,modificada_ms=excluded.modificada_ms
  returning id into ruta_uuid;
  delete from public.indicaciones where ruta_id=ruta_uuid;
  n:=0;
  for s in select value from jsonb_array_elements(coalesce(r->'steps','[]'::jsonb)) loop
   insert into public.indicaciones(ruta_id,orden,duracion_segundos,maniobra,calle,instruccion)
   values(ruta_uuid,n,coalesce((s->>'duration')::double precision,0),coalesce(s->>'maneuver',''),coalesce(s->>'street',''),coalesce(s->>'instruction',''))
   returning id into indicacion_uuid;
   m:=0;
   for p in select value from jsonb_array_elements(coalesce(s->'points','[]'::jsonb)) loop
    insert into public.puntos_indicacion(indicacion_id,orden,latitud,longitud)
    values(indicacion_uuid,m,(p->>0)::double precision,(p->>1)::double precision);
    m:=m+1;
   end loop;
   n:=n+1;
  end loop;
 end loop;
 for t in select value from jsonb_array_elements(coalesce(datos->'trips','[]'::jsonb)) loop
  rid:=t->>'route'; inicio:=(t->>'start')::bigint;
  select id into ruta_uuid from public.rutas where usuario_id=uid and clave_local=rid;
  if ruta_uuid is null then raise exception 'Falta una ruta para el recorrido'; end if;
  insert into public.recorridos(ruta_id,inicio_ms,fin_ms,metros,llego_destino,tipo)
  values(ruta_uuid,inicio,(t->>'end')::bigint,(t->>'meters')::integer,(t->>'arrived')::boolean,
   case when rid like 'free-%' or exists(select 1 from public.rutas where id=ruta_uuid and nombre='Conducción libre') then 'libre' else 'navegacion' end)
  on conflict (ruta_id,inicio_ms) do update set fin_ms=excluded.fin_ms,metros=excluded.metros,
   llego_destino=excluded.llego_destino,tipo=excluded.tipo
  returning id into recorrido_uuid;
  delete from public.puntos_recorrido where recorrido_id=recorrido_uuid;
  m:=0;
  for p in select value from jsonb_array_elements(coalesce(t->'track','[]'::jsonb)) loop
   insert into public.puntos_recorrido(recorrido_id,orden,latitud,longitud)
   values(recorrido_uuid,m,(p->>0)::double precision,(p->>1)::double precision);
   m:=m+1;
  end loop;
 end loop;
end;
$$;
revoke all on function public.leer_biblioteca() from public,anon;
revoke all on function public.guardar_biblioteca(jsonb) from public,anon;
grant execute on function public.leer_biblioteca() to authenticated;
grant execute on function public.guardar_biblioteca(jsonb) to authenticated;
