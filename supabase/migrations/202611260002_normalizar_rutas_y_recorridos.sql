create table public.rutas (
 usuario_id uuid not null references auth.users(id) on delete cascade,
 id text not null,
 nombre text not null,
 guardada boolean not null default false,
 favorita boolean not null default false,
 modificada_ms bigint not null default 0,
 primary key (usuario_id,id)
);
create table public.indicaciones (
 usuario_id uuid not null,
 ruta_id text not null,
 orden integer not null check (orden >= 0),
 duracion_segundos double precision not null default 0,
 maniobra text not null default '',
 calle text not null default '',
 instruccion text not null default '',
 primary key (usuario_id,ruta_id,orden),
 foreign key (usuario_id,ruta_id) references public.rutas(usuario_id,id) on delete cascade
);
create table public.puntos_indicacion (
 usuario_id uuid not null,
 ruta_id text not null,
 indicacion_orden integer not null,
 orden integer not null check (orden >= 0),
 latitud double precision not null check (latitud between -90 and 90),
 longitud double precision not null check (longitud between -180 and 180),
 primary key (usuario_id,ruta_id,indicacion_orden,orden),
 foreign key (usuario_id,ruta_id,indicacion_orden) references public.indicaciones(usuario_id,ruta_id,orden) on delete cascade
);
create table public.recorridos (
 usuario_id uuid not null,
 ruta_id text not null,
 inicio_ms bigint not null,
 fin_ms bigint not null,
 metros integer not null check (metros >= 0),
 llego_destino boolean not null,
 tipo text not null check (tipo in ('libre','navegacion')),
 primary key (usuario_id,ruta_id,inicio_ms),
 foreign key (usuario_id,ruta_id) references public.rutas(usuario_id,id) on delete cascade
);
create table public.puntos_recorrido (
 usuario_id uuid not null,
 ruta_id text not null,
 inicio_ms bigint not null,
 orden integer not null check (orden >= 0),
 latitud double precision not null check (latitud between -90 and 90),
 longitud double precision not null check (longitud between -180 and 180),
 primary key (usuario_id,ruta_id,inicio_ms,orden),
 foreign key (usuario_id,ruta_id,inicio_ms) references public.recorridos(usuario_id,ruta_id,inicio_ms) on delete cascade
);
create index recorridos_usuario_inicio on public.recorridos(usuario_id,inicio_ms desc);
create index rutas_usuario_modificacion on public.rutas(usuario_id,modificada_ms desc);

-- Conservar los datos ya respaldados en la biblioteca anterior.
insert into public.rutas(usuario_id,id,nombre,guardada,favorita,modificada_ms)
select l.user_id, r.obj->>'id', r.obj->>'title',
 coalesce((r.obj->>'saved')::boolean,false),coalesce((r.obj->>'favorite')::boolean,false),
 coalesce((r.obj->>'modifiedAt')::bigint,0)
from public.user_library l cross join lateral jsonb_array_elements(l.payload->'routes') r(obj)
on conflict do nothing;
insert into public.indicaciones(usuario_id,ruta_id,orden,duracion_segundos,maniobra,calle,instruccion)
select l.user_id,r.obj->>'id',(s.pos-1)::integer,coalesce((s.obj->>'duration')::double precision,0),
 coalesce(s.obj->>'maneuver',''),coalesce(s.obj->>'street',''),coalesce(s.obj->>'instruction','')
from public.user_library l cross join lateral jsonb_array_elements(l.payload->'routes') r(obj)
cross join lateral jsonb_array_elements(r.obj->'steps') with ordinality s(obj,pos)
on conflict do nothing;
insert into public.puntos_indicacion(usuario_id,ruta_id,indicacion_orden,orden,latitud,longitud)
select l.user_id,r.obj->>'id',(s.pos-1)::integer,(p.pos-1)::integer,
 (p.obj->>0)::double precision,(p.obj->>1)::double precision
from public.user_library l cross join lateral jsonb_array_elements(l.payload->'routes') r(obj)
cross join lateral jsonb_array_elements(r.obj->'steps') with ordinality s(obj,pos)
cross join lateral jsonb_array_elements(s.obj->'points') with ordinality p(obj,pos)
on conflict do nothing;
insert into public.recorridos(usuario_id,ruta_id,inicio_ms,fin_ms,metros,llego_destino,tipo)
select l.user_id,t.obj->>'route',(t.obj->>'start')::bigint,(t.obj->>'end')::bigint,
 (t.obj->>'meters')::integer,(t.obj->>'arrived')::boolean,
 case when t.obj->>'route' like 'free-%' or r.nombre='Conducción libre' then 'libre' else 'navegacion' end
from public.user_library l cross join lateral jsonb_array_elements(l.payload->'trips') t(obj)
join public.rutas r on r.usuario_id=l.user_id and r.id=t.obj->>'route'
on conflict do nothing;
insert into public.puntos_recorrido(usuario_id,ruta_id,inicio_ms,orden,latitud,longitud)
select l.user_id,t.obj->>'route',(t.obj->>'start')::bigint,(p.pos-1)::integer,
 (p.obj->>0)::double precision,(p.obj->>1)::double precision
from public.user_library l cross join lateral jsonb_array_elements(l.payload->'trips') t(obj)
cross join lateral jsonb_array_elements(t.obj->'track') with ordinality p(obj,pos)
join public.recorridos r on r.usuario_id=l.user_id and r.ruta_id=t.obj->>'route' and r.inicio_ms=(t.obj->>'start')::bigint
on conflict do nothing;

-- Cada cuenta solo accede a sus propias filas, incluidas las coordenadas.
do $$ declare tabla text; begin
 foreach tabla in array array['rutas','indicaciones','puntos_indicacion','recorridos','puntos_recorrido'] loop
  execute format('alter table public.%I enable row level security',tabla);
  execute format('revoke all on public.%I from anon',tabla);
  execute format('grant select,insert,update,delete on public.%I to authenticated',tabla);
  execute format('create policy "propietario" on public.%I for all to authenticated using ((select auth.uid())=usuario_id) with check ((select auth.uid())=usuario_id)',tabla);
 end loop;
end $$;
