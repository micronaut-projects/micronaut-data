-- Copyright 2017-2026 original authors.
-- Licensed under the Apache License, Version 2.0 (https://www.apache.org/licenses/LICENSE-2.0).
-- Install through a database migration in the schema that owns the notification function.
-- Arguments: notification channel, followed by exact mapped primary-key column names.
CREATE OR REPLACE FUNCTION micronaut_data_notify_change() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog
AS $micronaut$
DECLARE
    channel_name text;
    key_name text;
    key_names text[] := ARRAY[]::text[];
    old_expressions text[] := ARRAY[]::text[];
    new_expressions text[] := ARRAY[]::text[];
    key_value jsonb;
    old_values jsonb[];
    new_values jsonb[];
    old_keys jsonb := '{}'::jsonb;
    new_keys jsonb := '{}'::jsonb;
    missing_key text;
    operation_name text := TG_OP;
    payload jsonb;
BEGIN
    IF TG_NARGS < 2 THEN
        RAISE EXCEPTION 'micronaut_data_notify_change requires a channel and primary-key column names';
    END IF;
    channel_name := TG_ARGV[0];
    IF channel_name !~ '[^[:space:]]' OR octet_length(convert_to(channel_name, 'UTF8')) > 63 THEN
        RAISE EXCEPTION 'Notification channel must be non-blank and at most 63 UTF-8 bytes';
    END IF;
    IF TG_WHEN <> 'AFTER' OR NOT (
        (TG_LEVEL = 'ROW' AND TG_OP IN ('INSERT', 'UPDATE', 'DELETE')) OR
        (TG_LEVEL = 'STATEMENT' AND TG_OP = 'TRUNCATE')
    ) THEN
        RAISE EXCEPTION 'Use an AFTER ROW INSERT/UPDATE/DELETE or AFTER STATEMENT TRUNCATE trigger';
    END IF;
    FOR i IN 1..TG_NARGS - 1 LOOP
        key_name := TG_ARGV[i];
        IF key_name = '' OR key_name = ANY(key_names) THEN
            RAISE EXCEPTION 'Primary-key column names must be non-empty and distinct';
        END IF;
        key_names := array_append(key_names, key_name);
        -- Convert only the selected keys: unrelated columns may contain values that jsonb cannot represent.
        -- Quote the column identifier and bind the records separately from the SQL text:
        -- OLD as $1, and NEW as $2 for UPDATE or as $1 for INSERT.
        old_expressions := array_append(old_expressions, format('to_jsonb(($1).%I)', key_name));
        new_expressions := array_append(new_expressions,
            format('to_jsonb((%s).%I)', CASE WHEN TG_OP = 'UPDATE' THEN '$2' ELSE '$1' END, key_name));
    END LOOP;
    IF TG_OP <> 'TRUNCATE' THEN
        -- Read every key column of each record with one dynamic query, inside a single exception block
        -- per row. Each BEGIN ... EXCEPTION block opens a subtransaction, so it must not run per key column.
        -- An array constructor, unlike a function call, has no argument limit for wide composite keys.
        BEGIN
            IF TG_OP = 'UPDATE' THEN
                EXECUTE format('SELECT ARRAY[%s], ARRAY[%s]',
                    array_to_string(old_expressions, ', '), array_to_string(new_expressions, ', '))
                    INTO old_values, new_values USING OLD, NEW;
            ELSIF TG_OP = 'DELETE' THEN
                EXECUTE format('SELECT ARRAY[%s]', array_to_string(old_expressions, ', '))
                    INTO old_values USING OLD;
            ELSE
                EXECUTE format('SELECT ARRAY[%s]', array_to_string(new_expressions, ', '))
                    INTO new_values USING NEW;
            END IF;
        EXCEPTION WHEN undefined_column THEN
            SELECT k INTO missing_key FROM unnest(key_names) WITH ORDINALITY AS t(k, n)
            WHERE NOT EXISTS (
                SELECT 1 FROM pg_attribute
                WHERE attrelid = TG_RELID AND attname = k AND attnum > 0 AND NOT attisdropped
            )
            ORDER BY n LIMIT 1;
            RAISE EXCEPTION '% primary-key column % must exist and contain a non-null JSON scalar',
                CASE WHEN TG_OP = 'INSERT' THEN 'New' ELSE 'Old' END, coalesce(missing_key, '');
        END;
        FOR i IN 1..array_length(key_names, 1) LOOP
            key_name := key_names[i];
            IF TG_OP IN ('UPDATE', 'DELETE') THEN
                key_value := old_values[i];
                IF key_value IS NULL OR jsonb_typeof(key_value) NOT IN ('string', 'number', 'boolean') THEN
                    RAISE EXCEPTION 'Old primary-key column % must exist and contain a non-null JSON scalar', key_name;
                END IF;
                old_keys := old_keys || jsonb_build_object(key_name, key_value #>> '{}');
            END IF;
            IF TG_OP IN ('INSERT', 'UPDATE') THEN
                key_value := new_values[i];
                IF key_value IS NULL OR jsonb_typeof(key_value) NOT IN ('string', 'number', 'boolean') THEN
                    RAISE EXCEPTION 'New primary-key column % must exist and contain a non-null JSON scalar', key_name;
                END IF;
                new_keys := new_keys || jsonb_build_object(key_name, key_value #>> '{}');
            END IF;
        END LOOP;
    END IF;
    IF TG_OP = 'TRUNCATE' THEN
        operation_name := 'INVALIDATE';
    END IF;
    payload := jsonb_build_object(
        'version', 1, 'schema', TG_TABLE_SCHEMA, 'table', TG_TABLE_NAME,
        'operation', operation_name, 'oldKeys', old_keys, 'newKeys', new_keys
    );
    -- NOTIFY rejects payloads of 8000 bytes or more. Preserve the table identity on overflow.
    IF octet_length(payload::text) >= 8000 THEN
        payload := jsonb_build_object(
            'version', 1, 'schema', TG_TABLE_SCHEMA, 'table', TG_TABLE_NAME,
            'operation', 'INVALIDATE', 'oldKeys', '{}'::jsonb, 'newKeys', '{}'::jsonb
        );
    END IF;
    PERFORM pg_notify(channel_name, payload::text);
    RETURN NULL;
END;
$micronaut$;
