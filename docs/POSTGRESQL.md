# Native PostgreSQL setup

Use PostgreSQL 18. Make `initdb`, `pg_ctl`, `psql`, `createuser`, and `createdb` available in PowerShell from your PostgreSQL installation. Create two separate local clusters with per-cluster passwords. Each cluster listens only on IPv4 loopback and uses SCRAM password authentication. An existing PostgreSQL Windows service can keep running on its usual port.

| Environment | Port | Database and application role | Data directory |
| --- | --- | --- | --- |
| Development | 55432 | `homecloud_dev` | A persistent directory under your local app data |
| Integration test | 55433 | `homecloud_test` | A new directory in your user temp folder |

## Create and start a cluster

Select the variables for one environment. Repeat the setup with the other set of variables when you need the other cluster.

```powershell
# Development
$homecloudDatabase = 'homecloud_dev'
$homecloudPort = 55432
$homecloudPgHome = Join-Path $env:LOCALAPPDATA 'HomeCloud\postgres\dev'
```

```powershell
# Integration test
$homecloudDatabase = 'homecloud_test'
$homecloudPort = 55433
$homecloudPgHome = Join-Path ([IO.Path]::GetTempPath()) ('homecloud-pg-test-' + [guid]::NewGuid())
```

In the same PowerShell, create the data directory and start the cluster. If a port is already in use, choose a different free port and use it consistently in the database commands and JDBC URL. Stop if any command fails.

```powershell
New-Item -ItemType Directory -Force -Path $homecloudPgHome | Out-Null
$homecloudPgData = Join-Path $homecloudPgHome 'data'
$homecloudPgLog = Join-Path $homecloudPgHome 'postgres.log'
initdb -D $homecloudPgData -U homecloud_setup -A scram-sha-256 -W -E UTF8
pg_ctl -D $homecloudPgData -l $homecloudPgLog -o "-h 127.0.0.1 -p $homecloudPort" -w start
createuser -h 127.0.0.1 -p $homecloudPort -U homecloud_setup -P $homecloudDatabase
createdb -h 127.0.0.1 -p $homecloudPort -U homecloud_setup -O $homecloudDatabase $homecloudDatabase
```

`initdb` prompts for the cluster administrator password. `createuser` prompts for a separate application-role password and for the cluster administrator password. The application role owns only its application database so Flyway can manage its schema. Supply the application-role password to Spring Boot or the tests. Keep all passwords out of the repository, command arguments and shell history. `.env.example` lists example settings, and PowerShell must set them explicitly.

To stop the selected cluster, run `pg_ctl -D $homecloudPgData -m fast -w stop`. To restart an existing development cluster, reuse its directory and run the same `pg_ctl ... start` command. Create a new disposable test cluster for a fresh run. Test fixtures remain in the disposable cluster after verification, so stop that cluster before discarding its directory.

## Run integration tests

In the shell where the test cluster variables are set, run the following from the repository root. The tests require the dedicated `homecloud_test` database and role on loopback. The development connection settings have no effect on the test connection.

```powershell
$env:HOMECLOUD_TEST_DB_URL = "jdbc:postgresql://127.0.0.1:$homecloudPort/homecloud_test"
$env:HOMECLOUD_TEST_DB_PASSWORD = (Get-Credential -UserName 'homecloud_test' -Message 'Test PostgreSQL password').GetNetworkCredential().Password
Set-Location backend
.\mvnw.cmd verify
Remove-Item Env:HOMECLOUD_TEST_DB_PASSWORD
```

Use `.\mvnw.cmd test` for the HTTP contract tests without PostgreSQL. The integration suite checks that it is connecting to the expected database and role and rejects a database with existing relations before starting Spring Boot. Each full run needs a fresh disposable test database. It loads the application's bundled datasource settings with test credentials through the normal Hikari connection pool, checks migration and repeat startup, then exercises the schema constraints and JPA mappings.

V2 validates existing file and folder rows during migration. On a development database already using V1, invalid names or MIME values can stop startup. Review the reported rows and correct them deliberately before restarting. Flyway leaves the rows in place.
