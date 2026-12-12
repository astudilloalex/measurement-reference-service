"""Checks on the packaged service. Invoked only by the disposable postgres harness."""
import concurrent.futures
import http.client
import json
import os
import subprocess
import sys
import time
import uuid

SERVICE = int(os.environ["SERVICE_PORT"])
MANAGEMENT = int(os.environ["MANAGEMENT_PORT"])
SQL = ["docker", "exec", "-i", sys.argv[1], "psql", "-XqAt", "-v", "ON_ERROR_STOP=1", "-U", "postgres", "measurement_reference_service"]
RESOLVE = "/api/v1/measurement-units/resolve?system=CORE&code=KG"
KINDS = "/api/v1/quantity-kinds/list"
VALIDATE = "/api/v1/measurement-units/validate"
CONVERT = "/api/v1/measurements/convert"
HEADERS = {"Content-Type": "application/json", "User-Id": "integration"}


def query(sql):
    return subprocess.check_output(SQL, input=sql, text=True, timeout=20).strip()


def request(path, body=None, expected=200):
    management = path.startswith("/q/")
    port = MANAGEMENT if management else SERVICE
    process = str(uuid.uuid4())
    conn = http.client.HTTPConnection("127.0.0.1", port, timeout=10)
    headers = {} if management else {**HEADERS, "Process-Id": process}
    try:
        if body is None:
            conn.request("GET", path, headers=headers)
        else:
            conn.request("POST", path, json.dumps(body), headers)
        response = conn.getresponse()
        data = json.loads(response.read())
        assert response.status == expected, (path, data)
        if not management:
            assert data["status"] == expected, data
            assert response.getheader("Process-Id") == process
        return data
    finally:
        conn.close()


def identifier(code):
    return {"system": "CORE", "code": code}


def check_queries():
    count = """SELECT coalesce(sum(calls), 0) FROM pg_stat_statements
               WHERE userid='measurement_reference_runtime'::regrole AND query LIKE '%from unit_codes c%'"""
    for n in [1, 100]:
        before = int(query(count))
        items = [identifier("KG")] + [identifier(f"UNLISTED{i}") for i in range(1, n)]
        results = request(VALIDATE, {"items": items})["data"]["results"]
        assert int(query(count)) == before + 1, "Expected one SQL statement for the entire batch"
        assert [r["index"] for r in results] == list(range(n))
        assert [r["valid"] for r in results] == [True] + [False] * (n - 1)
    mixed = [identifier("KG"), {"system": "UCUM_CS", "code": "KGM"},
             {"system": "UCUM_CS", "code": "kg"}, identifier("kg"), identifier("KG")]
    assert [r["valid"] for r in request(VALIDATE, {"items": mixed})["data"]["results"]] == [
        True, False, True, False, True]


def check_slow():
    # Readers selecting rules must wait. A kind selector does not need the locked table.
    with subprocess.Popen(SQL, stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True) as lock:
        lock.stdin.write("BEGIN; LOCK TABLE unit_conversion_rules IN ACCESS EXCLUSIVE MODE; SELECT 'locked';\n")
        lock.stdin.flush()
        assert lock.stdout.readline().strip() == "locked"
        with concurrent.futures.ThreadPoolExecutor(2) as pool:
            slow = pool.submit(request, RESOLVE, None, 503)
            cancel = http.client.HTTPConnection("127.0.0.1", SERVICE)
            cancel.request("GET", RESOLVE, headers={**HEADERS, "Process-Id": str(uuid.uuid4())})
            time.sleep(.2)
            assert request(KINDS)["data"]
            assert not slow.done()
            cancel.close()
            assert slow.result()["code"] == "REFERENCE_STORE_UNAVAILABLE"
        lock.stdin.write("ROLLBACK;\n")
        lock.stdin.close()
        assert lock.wait(timeout=10) == 0


def check_outage():
    query("""ALTER ROLE measurement_reference_runtime NOLOGIN;
             SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE usename='measurement_reference_runtime';""")
    try:
        assert request("/q/health/live")["status"] == "UP"
        assert request("/q/health/ready", expected=503)["status"] == "DOWN"
        assert request(RESOLVE, expected=503)["code"] == "REFERENCE_STORE_UNAVAILABLE"
    finally:
        query("ALTER ROLE measurement_reference_runtime LOGIN;")
    assert request("/q/health/ready")["status"] == "UP"
    with concurrent.futures.ThreadPoolExecutor(6) as pool:
        assert all(item["data"]["active"] for item in pool.map(request, [RESOLVE] * 12))
    assert query("""SELECT count(*) FROM pg_stat_activity WHERE usename='measurement_reference_runtime'
                    AND state <> 'idle'""") == "0"


def state():
    tables = ["quantity_kinds", "measurement_units", "unit_codes", "unit_conversion_rules"]
    return query("".join(f"SELECT md5(json_agg(t ORDER BY id)::text) FROM {table} t;" for table in tables))


def check_revisions():
    rule = query("""INSERT INTO unit_conversion_rules(unit_id, valid_from, multiplier_numerator,
                  denominator, source_reference, created_at, created_by)
                  SELECT unit_id, now()+interval '4 seconds', 2,1000,'fixture',now(),'test'
                  FROM unit_codes WHERE code_system='CORE' AND code='GRM' RETURNING id;""")
    before = state()
    sample = dict(value="1000", scale=0, roundingMode="UNNECESSARY")
    sample.update({"from": identifier("GRM"), "to": identifier("KG")})
    old = request(CONVERT, sample)["data"]
    assert old["value"] == "1" and old["sourceRuleId"] != rule
    query("""SELECT pg_sleep(greatest(0,extract(epoch FROM max(valid_from)-clock_timestamp())))
             FROM unit_conversion_rules;""")
    with concurrent.futures.ThreadPoolExecutor(6) as pool:
        for result in pool.map(lambda _: request(CONVERT, sample), range(12)):
            assert result["data"]["sourceRuleId"] == rule and result["data"]["value"] == "2"
    assert request(CONVERT, dict(sample, to=identifier("XX")), 404)["code"] == "UNKNOWN_UNIT"
    assert state() == before


def check_missing_catalog():
    # V2 already has a complete seed, so reference counts alone cannot detect a missing V3.
    definition = query("""SELECT pg_get_constraintdef(oid) FROM pg_constraint
                          WHERE conrelid='unit_conversion_rules'::regclass AND conname='exact_multiplier';""")
    assert definition
    for damage, repair in [
        ("ALTER TABLE unit_conversion_rules DROP CONSTRAINT exact_multiplier",
         "ALTER TABLE unit_conversion_rules ADD CONSTRAINT exact_multiplier " + definition),
        ("ALTER TABLE unit_codes RENAME TO unavailable_codes",
         "ALTER TABLE unavailable_codes RENAME TO unit_codes"),
        ("UPDATE unit_codes SET is_active=false WHERE code_system='CORE' AND code='KEL'",
         "UPDATE unit_codes SET is_active=true WHERE code_system='CORE' AND code='KEL'"),
        ("UPDATE unit_codes SET is_preferred=false WHERE is_preferred AND code_system='CORE'",
         "UPDATE unit_codes SET is_preferred=true WHERE code_system='CORE' AND code<>'KG'")
    ]:
        query(damage)
        try:
            assert request("/q/health/live")["status"] == "UP"
            assert request("/q/health/ready", expected=503)["status"] == "DOWN"
        finally:
            query(repair)
        assert request("/q/health/ready")["status"] == "UP"


if __name__ == "__main__":
    label = subprocess.check_output(["docker", "inspect", "--format",
                                     '{{ index .Config.Labels "measurement.disposable" }}',
                                     sys.argv[1]], text=True).strip()
    if label != "yes":
        raise RuntimeError("Requires a disposable PostgreSQL test container")
    check_queries()
    check_slow()
    check_outage()
    check_missing_catalog()
    check_revisions()
    print("Packaged statement counts, concurrency, recovery and effective revisions passed")
