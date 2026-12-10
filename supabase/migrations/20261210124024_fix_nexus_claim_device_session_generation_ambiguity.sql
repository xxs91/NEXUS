-- NEXUS: fix ambiguous session_generation reference in device claim RPC.
-- Applied to Supabase project nexus-core (nxztglauevgpheslgqai).
-- Keeps the existing single-active-device-per-account behavior and return contract.

CREATE OR REPLACE FUNCTION public.nexus_claim_device_session(
  p_device_id text,
  p_device_label text DEFAULT 'Android device'::text
)
RETURNS TABLE(
  accepted boolean,
  replaced_previous_device boolean,
  session_generation bigint
)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO 'public', 'pg_temp'
AS $function$
DECLARE
  v_user_id uuid := auth.uid();
  v_previous_device text;
  v_generation bigint;
BEGIN
  IF v_user_id IS NULL THEN
    RAISE EXCEPTION 'Authentication required';
  END IF;

  IF p_device_id IS NULL
     OR length(trim(p_device_id)) < 16
     OR length(p_device_id) > 128 THEN
    RAISE EXCEPTION 'Invalid device identifier';
  END IF;

  PERFORM pg_advisory_xact_lock(hashtextextended(v_user_id::text, 0));

  SELECT s.device_id, s.session_generation
    INTO v_previous_device, v_generation
    FROM public.nexus_device_sessions AS s
   WHERE s.user_id = v_user_id
   FOR UPDATE;

  IF NOT FOUND THEN
    INSERT INTO public.nexus_device_sessions(user_id, device_id, device_label)
    VALUES (
      v_user_id,
      p_device_id,
      left(coalesce(nullif(trim(p_device_label), ''), 'Android device'), 80)
    )
    RETURNING nexus_device_sessions.session_generation INTO v_generation;

    RETURN QUERY SELECT true, false, v_generation;
    RETURN;
  END IF;

  IF v_previous_device = p_device_id THEN
    UPDATE public.nexus_device_sessions AS s
       SET device_label = left(coalesce(nullif(trim(p_device_label), ''), 'Android device'), 80),
           last_seen_at = now()
     WHERE s.user_id = v_user_id;

    RETURN QUERY SELECT true, false, v_generation;
    RETURN;
  END IF;

  UPDATE public.nexus_device_sessions AS s
     SET device_id = p_device_id,
         device_label = left(coalesce(nullif(trim(p_device_label), ''), 'Android device'), 80),
         session_generation = s.session_generation + 1,
         claimed_at = now(),
         last_seen_at = now()
   WHERE s.user_id = v_user_id
   RETURNING s.session_generation INTO v_generation;

  RETURN QUERY SELECT true, true, v_generation;
END;
$function$;
