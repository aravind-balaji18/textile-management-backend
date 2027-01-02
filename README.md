# Textile Management Backend

Spring Boot REST API and PostgreSQL persistence for the textile management application.

The backend depends on `com.aarudh:textile-management-commons:0.6.0`. With JDK 21, run `mvn clean install` in the matching commons checkout first. For a published release, configure Maven credentials in `~/.m2/settings.xml` using server id `github` and a GitHub personal access token (classic) with `read:packages`. Keep the token out of source control.

```bash
mvn test
```

## First administrator and startup

Back up the database before upgrading. Hibernate's existing `ddl-auto=update` creates `app_users`, `app_roles`, `app_user_roles` and `app_role_permissions`. The **first** startup with no accounts requires `STARTUP_ADMIN_USERNAME` and `STARTUP_ADMIN_PASSWORD` in the backend environment. Use a unique password of at least 12 characters and at most 72 UTF-8 bytes. There are no default credentials. For example, in macOS zsh:

```zsh
export STARTUP_ADMIN_USERNAME=owner
read -rs 'STARTUP_ADMIN_PASSWORD?Initial admin password: '; echo
export STARTUP_ADMIN_PASSWORD
mvn spring-boot:run
```

Sign in from the matching desktop client. After the first successful startup, remove both variables from the launch environment (`unset STARTUP_ADMIN_USERNAME STARTUP_ADMIN_PASSWORD` in that shell after stopping the process). Restarting does not change existing accounts or reset passwords. For subsequent starts:

```bash
mvn spring-boot:run
```

The API uses `/api/v1` and listens on port `8080` by default. Configure PostgreSQL with `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, and `SPRING_DATASOURCE_PASSWORD`. Set `FILE_STORAGE_LOCATION` to the writable directory used for uploaded documents.

## Access

Use HTTPS for connections outside localhost and set `SERVER_SERVLET_SESSION_COOKIE_SECURE=true` when serving over HTTPS. Passwords are hashed with bcrypt. The desktop keeps the session cookie and CSRF token in memory. Idle sessions expire after 30 minutes; reminder polling counts as activity. Sessions expire after 12 hours even when polling. Account updates, including password resets and disabling an account, or a change in effective permissions revoke access on the next request.

Under `/api/v1/windows`, keep one cookie jar per sign-in:

1. GET `/auth/csrf` for a plain-text token. POST `/auth/login` as `application/x-www-form-urlencoded` with `username`, `password` and the token in the `X-CSRF-TOKEN` header (204 on success).
2. GET `/auth/session` for username, roles, permissions and a fresh `csrfToken`. Send that token as `X-CSRF-TOKEN` for every write, including uploads and POST `/auth/logout`.
3. GET `/admin/access` and POST `/admin/users` or `/admin/roles` require `MANAGE_USERS`. Include the current `version` for edits; omit it for creation. Conflicts return 409.

Only `ADMIN` grants `MANAGE_USERS` and `CONFIGURE_WORKFLOW`. Signed-in users can select templates via GET `/workflow/templates`, work with orders and checklists, and view customers. The workflow configuration list, save and preview require `CONFIGURE_WORKFLOW`. Customer creation (POST `/customers`) requires `CREATE_CUSTOMER`; editing (PUT `/customers/{id}`) requires `EDIT_CUSTOMER`. A customer must have a name and at least one of email or phone; office address, shipping address, and GST number are optional.

## Document workflows

Back up PostgreSQL and `FILE_STORAGE_LOCATION` together before upgrading. The existing Hibernate `ddl-auto=update` setting creates `workflow_templates` and `workflow_departments`, and adds nullable `workflow_config` and `workflow_progress` text columns to `purchase_orders`. Use a schema-owning account for this update. No new `po_documents.document_type` values are needed. Existing orders without a snapshot use revision 0, not a later template retroactively. Existing uploads are included as version 1; historical free-text production logs are not replayed.

`/api/v1/windows/workflow` lists (GET) and saves (POST) templates. `GET /departments` and `PUT /departments` manage the shared department dropdown options; both require `CONFIGURE_WORKFLOW`. `GET /active-orders?type=DOMESTIC` returns open orders of one type for applying a revision; it also requires `CONFIGURE_WORKFLOW`. POST `/preview` takes a sample PO creation time and projects the process/document schedule from configured process maximums; it does not create or change an order and does not use a delivery date. GET `/{id}` reads a PO checklist, POST `/{id}` records a sequenced action, and `/{id}/files` accepts uploads (POST) and serves numbered versions (GET). Workflow writes lock the PO; refresh after a conflict. New uploads use unique filenames under the PO UUID. Removing a current upload keeps its history. `MAX_DOCUMENT_SIZE` and `MAX_REQUEST_SIZE` default to 20MB and 21MB.

The server stores event timestamps in its local clock, like existing POs. Keep its time zone stable. The template zone controls calendar deadlines and reminders. Each process's configured maximum time starts at its actual `STARTED` event; exceeding it raises an overdue alert. Completing a process records the actual handoff time, so dependent processes and document deadlines follow early or late completion. A document can be required for a process and due by its preceding process's maximum completion (or earlier actual completion), or after that process actually completes. Required documents block their process until received/approved. The process maxima form the estimated end-to-end timeline; preview assumes eligible work starts promptly and required documents arrive on time. Mandatory domestic/export dispatch uploads cannot be waived. Mandatory processes and closure documents must be satisfied before dispatch can close the PO.

Responsible teams and escalation recipients are displayed to clients, not access-control rules or email delivery addresses.
