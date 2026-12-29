# Private Windows desktop deployment

This is an operator-run procedure for the production desktop, not the development laptop. Issue [#19](https://github.com/aislam5/HomeCloud/issues/19). Do not execute provisioning, restore or Tailscale changes on development services. Production acceptance requires the reboot and second-device checks below on the desktop.

## Layout and identities

Choose an absolute deployment root outside every Git checkout. Under it create `releases/<version>/`, `tools/`, `config/`, `logs/`, and `current.json`. Keep storage in a separate configurable absolute directory, and backups in another private location outside both the deployment and storage trees. Never place private files under a web document root. Do not use the development database, PostgreSQL cluster, login or storage. Install supported Java 17, PostgreSQL 18 and Tailscale on the desktop; Node and Maven are build-machine tools only.

Create a dedicated local **non-administrator** Windows account for HomeCloud with a strong unique password, batch logon rights, and no interactive-use requirement. It must not be in Administrators. Use a separate PostgreSQL service identity. Bind PostgreSQL to loopback, use SCRAM authentication, and provision a new `homecloud_prod` database owned by the non-superuser `homecloud_prod` role (no CREATEDB, CREATEROLE or replication privileges). Prompt for passwords; never put actual passwords in SQL scripts, command lines, shell history or Git. Keep production credentials different from all development and test credentials.

Grant the HomeCloud identity read/execute access to Java, immutable release directories and launcher scripts. Administrators maintain those files; HomeCloud must not modify its binaries, launcher or `current.json`. Grant that identity modify access only to its dedicated storage and logs. Set the storage owner to that identity before the first start; the storage provider enforces owner-only permissions. Protect `config/runtime.json` with inheritance disabled and read access only for the HomeCloud identity, SYSTEM and Administrators. Protect its parent directory against changes by other users. Audit ACLs with `Get-Acl`/`icacls`; do not recursively rewrite unrelated directories. Store backup credentials separately from runtime credentials. Backup access must not be granted to normal application users.

Create `config/runtime.json` on the desktop using a protected editor or credential prompt. The following is a schema example; replace placeholders locally, not in source control:

```json
{
  "HOMECLOUD_DB_URL": "jdbc:postgresql://127.0.0.1:5432/homecloud_prod",
  "HOMECLOUD_DB_USER": "homecloud_prod",
  "HOMECLOUD_DB_PASSWORD": "<unique production password>",
  "HOMECLOUD_STORAGE_ROOT": "<absolute dedicated private storage directory>",
  "SERVER_PORT": "18081"
}
```

Ensure the chosen loopback port is unused. The launcher forwards only explicit application settings and a small Windows environment allowlist to Java, excluding inherited Spring/JVM overrides. It fixes the production profile and loopback binding. It verifies the selected JAR checksum, the configuration ACL, production database identity and storage location. Configuration, release selection and artifacts must have no reparse points in their paths, and the configuration directory must deny modification by unrelated identities. Local configuration validation complements operator separation checks; it cannot prove that a production password was never reused elsewhere.

Direct JAR startup with the production profile also validates effective cookie settings (Secure, HttpOnly, SameSite Lax or Strict, cookie-only session tracking), disabled container multipart parsing, database URL/role/password and local absolute storage. Existing storage ancestors are inspected without following links, including Windows junctions, before database initialization. These checks supplement the least-privilege account and protected directory layout.

## Build, install and automatic startup

1. On the build machine, run `scripts/Build-Deployment.ps1 -OutputDirectory <new-release-directory>` to create a fresh release directory. Use a separate build checkout if a Vite development server is running. Run the isolated release and [deployment checks](TESTING.md#production-packaging-and-isolated-deployment-checks) first. Inspect `release.json` and require reviewed committed source (`sourceDirty: false`) before a production transfer. Transfer the complete artifact directory through a trusted channel; verify its SHA256SUMS against the build output. A checksum detects accidental changes, not an attacker able to replace both files.
2. Place the release under `releases/<version>`. Copy the reviewed `scripts/deployment/Start-HomeCloud.ps1` to `tools/`. Create `current.json` containing `{"release":"<version>"}`. Do not modify a published release in place.
3. Under the dedicated HomeCloud identity, run `tools/Start-HomeCloud.ps1 -DeploymentRoot <root> -JavaPath <java.exe> -ValidateOnly`. Resolve ACL and configuration errors before startup.
4. From an elevated operator PowerShell, invoke `scripts/deployment/Register-HomeCloudTask.ps1 -DeploymentRoot <root> -JavaPath <java.exe> -Credential (Get-Credential)` using the dedicated local account. Registration rejects service identities, the built-in Administrator (including renamed accounts), local Administrators members, and nonlocal accounts. Failure to resolve the account or enumerate group membership blocks registration. This stores a password-logon task, limited privilege, triggered at system startup, with no interactive login and no execution time limit. Windows protects the stored credential; rotate it in the task when the account password changes. Maintain a signed-script policy if required by the desktop; the task does not bypass execution policy.
5. Inspect the registered task principal and action before starting it. `Start-ScheduledTask -TaskName HomeCloud`. The launcher supervises Java and retries after exits, including database unavailability during boot. Inspect private `logs/homecloud.log`, `logs/supervisor.log`, `logs/java-stdout.log` and `logs/java-stderr.log`. The last two capture JVM failures before application logging starts. Supervisor and JVM stream logs rotate at 5 MiB with one previous file (`.1`); application logs retain their existing seven-day/100 MB policy. A transient failure to write supervisor/JVM diagnostics does not stop supervision. Do not distribute logs without reviewing them for private metadata.

To stop for maintenance, disable the task first, stop it, and verify that **its specific Java child** has stopped before proceeding. Scheduled Task termination can leave child processes on some configurations. Match the command line and deployment JAR; never use a blanket `Stop-Process java`. Confirm the configured listener is closed and the database shows no HomeCloud connections. Do not take a backup or switch a release while any writer remains. Re-enable and start the task after maintenance. The supervisor retries the same selected release; release selection is read at supervisor startup.

Provision the initial administrator once, using the existing documented environment-based mechanism in a separate controlled production bootstrap invocation under the same account, with the same production profile and secure settings. The persistent launcher intentionally rejects bootstrap settings. Clear all bootstrap credentials afterward. Do not launch a second application instance while bootstrapping.

## Private HTTPS without disrupting Ollama

Tailscale Serve is the only supported entry point. Never enable Funnel, public port forwarding, a public listener or the Vite development server. Leave the existing Ollama service, ports, task and Tailscale routes unchanged.

On the desktop, inspect `tailscale status`, `tailscale serve status` and `tailscale serve status --json` first. Save the existing Serve configuration privately for comparison. Select an unused HTTPS port dedicated to HomeCloud; if 443 already serves Ollama, leave it untouched and use an unused Serve HTTPS port allowed by the installed Tailscale version, such as 8443. Check current official Serve help for supported ports. Ensure HTTPS is enabled in the tailnet; enabling it may require owner approval. Limit tailnet grants/ACLs to intended users/devices.

After confirming the chosen port has no route, add only that listener, for example `tailscale serve --bg --https=8443 http://127.0.0.1:18081`. Inspect Serve status again and compare every existing Ollama mapping. Do not use `serve reset`, wildcard rewrites or any Funnel command. If removing HomeCloud later, disable only its dedicated listener using the installed CLI's port-specific `off` syntax after checking help. Do not restore an entire old global config over newer unrelated mappings.

The browser uses `https://<desktop-tailnet-name>:8443/` for both UI and API. Secure cookies remain enabled, and the backend ignores forwarded headers; authorization uses HomeCloud accounts, not proxy identity headers. Rate limits currently share the proxy peer bucket. The launcher pins classpath configuration and holds an exclusive supervisor lock. Normal termination cleans up its Java child; forcible task termination still requires the explicit maintenance verification above. Tailscale must run as its Windows service so Serve persists without user login. Verify it after reboot. Test from another authorized tailnet device and from a device without tailnet access; the latter must not reach HomeCloud.

References: [Tailscale Serve](https://tailscale.com/docs/features/tailscale-serve), [Serve CLI](https://tailscale.com/docs/reference/tailscale-cli/serve), [Scheduled Task password logon](https://learn.microsoft.com/en-us/windows/win32/taskschd/security-contexts-for-running-tasks), [PostgreSQL 18 pg_dump](https://www.postgresql.org/docs/18/app-pgdump.html), [PostgreSQL 18 pg_restore](https://www.postgresql.org/docs/18/app-pgrestore.html).

## Update and rollback

Build and test the new version outside production. Record old/new release IDs, commit, checksum, migration versions and schema compatibility. Quiesce writes using the stop procedure above. Take a coordinated backup before any migration. Copy the new immutable release, verify hashes, change `current.json` atomically through a same-directory temporary file, validate under the service account, and restart the task. Flyway applies migrations before requests are accepted. Check health, HTTPS login, upload/download byte matching and logs before declaring success.

For a code-only rollback, stop and quiesce the service, confirm the old code supports the current schema, select the previous immutable release and restart. Never assume replacing a JAR reverses Flyway migrations. If schema compatibility is unknown or broken, restore the matched pre-update database **and storage** to fresh destinations and run the matching release there, verify, then deliberately switch configuration while stopped. Preserve the failed deployment for diagnosis. Do not run a down-migration or delete production data to force an old binary to start.

## Coordinated backup

Use a maintenance window. Disable/stop HomeCloud and verify no Java child, DB sessions or writers remain. Keep PostgreSQL running for `pg_dump`. With a dedicated backup identity and a protected `.pgpass` file outside Git, run `pg_dump -h 127.0.0.1 -p <production-port> -U <backup-role> -d homecloud_prod -Fc -f <new-backup-directory>/database.dump` and check the exit code. Copy the **entire** paired storage tree including staged/recovery objects into the same new backup set; check every copy error. Do not copy live storage alongside a live database dump, and do not copy PostgreSQL's running data directory.

Record UTC time, release and checksum, Java/PostgreSQL versions, Flyway version, storage configuration and an inventory/checksums of all copied files. Keep secrets in a separately protected recovery record; never include them in general manifests. Verify `pg_restore --list` succeeds, verify copied file checksums and retain an encrypted offline/off-host copy under restricted ACLs. Mark the set complete only after both parts verify. Restart HomeCloud only after the copy is complete. Retention and deletion require an explicit operator policy; these scripts never delete backup sets.

## Isolated restoration drill and disaster recovery

Restore into a **fresh disposable PostgreSQL cluster/port**, fresh owned database, and empty private storage directory. Never target development or production endpoints. Give restored data the same confidentiality as production. Keep the restored service off Tailscale and any shared network, disable its autostart, and use a separate loopback port. Verify destinations and ownership before each command.

Use `pg_restore --exit-on-error --no-owner --no-privileges -h 127.0.0.1 -p <isolated-port> -U <isolated-owner> -d <fresh-db> <backup>/database.dump` and check exit code. Do not use `--clean`, `--create` or drop an existing database. Copy the matching backed-up storage into the empty destination, then assign ownership and private ACLs to the isolated application identity. Compare manifest checksums before starting; keep a pristine backup because startup recovery may reconcile interrupted operations.

Run the exact backed-up release with isolated credentials and paths, verify migrations and private permissions, log in with a recovered account, compare downloaded bytes against the manifest, inspect counts/quota, and exercise a disposable upload/delete. Confirm unrelated development and production data remain unchanged. For real disaster recovery, perform this same restore first, then explicitly switch the stopped desktop service to the verified restored database/storage pair. Never point a different database at existing unpaired storage. Document the observed recovery time and data loss window.

## Acceptance record still required on the desktop

The repository's isolated checks do not establish successful production installation. Record a cold reboot with no user login, automatic PostgreSQL and HomeCloud recovery, HTTPS access from the laptop, owner/CSRF denial, persisted upload bytes, a restore drill, and unchanged Ollama connectivity/configuration. If any prerequisite is unavailable, retain it as an explicit deployment blocker.
