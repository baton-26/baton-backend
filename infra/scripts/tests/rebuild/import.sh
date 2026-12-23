# check-https.sh에서 시작한 새 일회용 DB에서만 실행한다.
import_catalog() {
    local file
    [[ $data_project == baton-tls-*-data && $BATON_POSTGRES_DATA_DIR == "$root/postgres" ]]
    [[ $BATON_SES_ENABLED == false && -z $BATON_SES_USERNAME && -z $BATON_SES_PASSWORD ]]
    [[ $(data exec -T postgres psql -Atqw -U baton -d baton -c "SELECT count(*) FROM pg_tables WHERE schemaname='public'") == 0 ]]
    data exec -T postgres psql -Xqw -U baton -d baton -v ON_ERROR_STOP=1 -c 'CREATE EXTENSION IF NOT EXISTS btree_gist'
    for file in schema catalog; do
        [[ -s $BATON_REBUILD_DIR/$file && ! -L $BATON_REBUILD_DIR/$file ]]
        data exec -T postgres pg_restore -w --schema=public --exit-on-error --no-owner --no-acl -U baton -d baton < "$BATON_REBUILD_DIR/$file"
    done
    # 사용자 관련 행이 하나라도 넘어왔으면 앱을 시작하지 않는다.
    data exec -T postgres psql -Xqw -U baton -d baton -v ON_ERROR_STOP=1 <<'SQL'
DO $$
DECLARE item record; populated boolean;
BEGIN
    IF NOT EXISTS (SELECT 1 FROM public.flyway_schema_history WHERE success)
        OR NOT EXISTS (SELECT 1 FROM public.region)
        OR to_regclass('public.account') IS NULL THEN
        RAISE EXCEPTION 'missing restored structure';
    END IF;
    FOR item IN SELECT tablename FROM pg_tables WHERE schemaname='public'
                   AND tablename NOT IN ('region', 'flyway_schema_history') LOOP
        EXECUTE format('SELECT EXISTS(SELECT 1 FROM public.%I)', item.tablename) INTO populated;
        IF populated THEN RAISE EXCEPTION 'unexpected row in isolated database'; END IF;
    END LOOP;
END $$;
SQL
    [[ $(data exec -T redis redis-cli DBSIZE | tr -d '\r') == 0 ]]
    if [[ ${BATON_EXPECT_WAL:-} == 1 ]]; then
        [[ $(data exec -T postgres psql -XAtqw -U baton -d baton -c "SELECT count(*) FROM region WHERE id='9900000000'") == 1 ]]
    fi
    echo 'REBUILD_EMPTY_PRIVATE_TABLES_OK'
}
