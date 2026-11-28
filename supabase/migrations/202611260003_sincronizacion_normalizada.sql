create or replace function public.leer_biblioteca()
returns jsonb language sql stable security invoker set search_path = '' as $$
select jsonb_build_object(
 'routes',coalesce((select jsonb_agg(jsonb_build_object(
  'id',r.id,'title',r.nombre,'saved',r.guardada,'favorite',r.favorita,'modifiedAt',r.modificada_ms,
  'steps',coalesce((select jsonb_agg(jsonb_build_object(
   'duration',i.duracion_segundos,'maneuver',i.maniobra,'street',i.calle,'instruction',i.instruccion,
   'points',coalesce((select jsonb_agg(jsonb_build_array(p.latitud,p.longitud) order by p.orden)
    from public.puntos_indicacion p where p.usuario_id=i.usuario_id and p.ruta_id=i.ruta_id and p.indicacion_orden=i.orden),'[]'::jsonb)
  ) order by i.orden) from public.indicaciones i where i.usuario_id=r.usuario_id and i.ruta_id=r.id),'[]'::jsonb)
 ) order by r.modificada_ms,r.id) from public.rutas r where r.usuario_id=(select auth.uid())),'[]'::jsonb),
 'trips',coalesce((select jsonb_agg(jsonb_build_object(
  'route',t.ruta_id,'start',t.inicio_ms,'end',t.fin_ms,'meters',t.metros,'arrived',t.llego_destino,
  'track',coalesce((select jsonb_agg(jsonb_build_array(p.latitud,p.longitud) order by p.orden)
    from public.puntos_recorrido p where p.usuario_id=t.usuario_id and p.ruta_id=t.ruta_id and p.inicio_ms=t.inicio_ms),'[]'::jsonb)
 ) order by t.inicio_ms) from public.recorridos t where t.usuario_id=(select auth.uid())),'[]'::jsonb)
);
$$;
create or replace function public.guardar_biblioteca(datos jsonb)
returns void language plpgsql security invoker set search_path = '' as $$
declare uid uuid := (select auth.uid()); r jsonb; s jsonb; p jsonb; t jsonb; n integer; m integer; rid text; inicio bigint;
begin
 if uid is null then raise exception 'Se necesita iniciar sesión'; end if;
 for r in select value from jsonb_array_elements(coalesce(datos->'routes','[]'::jsonb)) loop
  rid := r->>'id';
  insert into public.rutas(usuario_id,id,nombre,guardada,favorita,modificada_ms)
  values(uid,rid,r->>'title',coalesce((r->>'saved')::boolean,false),coalesce((r->>'favorite')::boolean,false),coalesce((r->>'modifiedAt')::bigint,0))
  on conflict (usuario_id,id) do update set nombre=excluded.nombre,guardada=excluded.guardada,
   favorita=excluded.favorita,modificada_ms=excluded.modificada_ms;
  delete from public.indicaciones where usuario_id=uid and ruta_id=rid;
  n:=0;
  for s in select value from jsonb_array_elements(coalesce(r->'steps','[]'::jsonb)) loop
   insert into public.indicaciones(usuario_id,ruta_id,orden,duracion_segundos,maniobra,calle,instruccion)
   values(uid,rid,n,coalesce((s->>'duration')::double precision,0),coalesce(s->>'maneuver',''),coalesce(s->>'street',''),coalesce(s->>'instruction',''));
   m:=0;
   for p in select value from jsonb_array_elements(coalesce(s->'points','[]'::jsonb)) loop
    insert into public.puntos_indicacion(usuario_id,ruta_id,indicacion_orden,orden,latitud,longitud)
    values(uid,rid,n,m,(p->>0)::double precision,(p->>1)::double precision);
    m:=m+1;
   end loop;
   n:=n+1;
  end loop;
 end loop;
 for t in select value from jsonb_array_elements(coalesce(datos->'trips','[]'::jsonb)) loop
  rid:=t->>'route'; inicio:=(t->>'start')::bigint;
  insert into public.recorridos(usuario_id,ruta_id,inicio_ms,fin_ms,metros,llego_destino,tipo)
  values(uid,rid,inicio,(t->>'end')::bigint,(t->>'meters')::integer,(t->>'arrived')::boolean,
   case when rid like 'free-%' or exists(select 1 from public.rutas where usuario_id=uid and id=rid and nombre='Conducción libre') then 'libre' else 'navegacion' end)
  on conflict (usuario_id,ruta_id,inicio_ms) do update set fin_ms=excluded.fin_ms,metros=excluded.metros,
   llego_destino=excluded.llego_destino,tipo=excluded.tipo;
  delete from public.puntos_recorrido where usuario_id=uid and ruta_id=rid and inicio_ms=inicio;
  m:=0;
  for p in select value from jsonb_array_elements(coalesce(t->'track','[]'::jsonb)) loop
   insert into public.puntos_recorrido(usuario_id,ruta_id,inicio_ms,orden,latitud,longitud)
   values(uid,rid,inicio,m,(p->>0)::double precision,(p->>1)::double precision);
   m:=m+1;
  end loop;
 end loop;
end;
$$;
revoke all on function public.leer_biblioteca() from public,anon;
revoke all on function public.guardar_biblioteca(jsonb) from public,anon;
grant execute on function public.leer_biblioteca() to authenticated;
grant execute on function public.guardar_biblioteca(jsonb) to authenticated;
