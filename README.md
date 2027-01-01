# Textile Management Backend

Spring Boot REST API and PostgreSQL persistence for the textile management application.

The backend depends on `com.aarudh:textile-management-commons:0.3.0`. Run `mvn clean install` in the matching commons checkout first. For a published release, configure Maven credentials in `~/.m2/settings.xml` using server id `github` and a GitHub personal access token (classic) with `read:packages`. Keep the token out of source control.

```bash
mvn test
```

Start the API with:

```bash
mvn spring-boot:run
```

The API uses `/api/v1` and listens on port `8080` by default. Configure PostgreSQL with `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, and `SPRING_DATASOURCE_PASSWORD`. Set `FILE_STORAGE_LOCATION` to the writable directory used for uploaded documents.

Customer records are managed through `/api/v1/windows/customers`. A customer must have a name and at least one of email or phone; office address, shipping address, and GST number are optional.

## Document workflows

Back up PostgreSQL and `FILE_STORAGE_LOCATION` together before upgrading. The existing Hibernate `ddl-auto=update` setting creates `workflow_templates` and adds nullable `workflow_config` and `workflow_progress` text columns to `purchase_orders`. Use a schema-owning account for this update. No new `po_documents.document_type` values are needed. Existing orders without a snapshot use revision 0, not a later template retroactively. Existing uploads are included as version 1; historical free-text production logs are not replayed.

`/api/v1/windows/workflow` lists (GET) and saves (POST) templates. POST `/preview` under this path evaluates hypothetical dates without writing. GET `/{id}` reads a PO checklist, POST `/{id}` records a sequenced action, and `/{id}/files` accepts uploads (POST) and serves numbered versions (GET). Workflow writes lock the PO; refresh after a conflict. New uploads use unique filenames under the PO UUID. Removing a current upload keeps its history. `MAX_DOCUMENT_SIZE` and `MAX_REQUEST_SIZE` default to 20MB and 21MB.

The server stores event timestamps in its local clock, like existing POs. Keep its time zone stable. The template zone controls calendar deadlines and reminders. Mandatory domestic/export dispatch uploads cannot be waived. Additional blocking documents and mandatory processes must be satisfied before dispatch can close the PO.

Use a trusted network: the existing API does not authenticate users or enforce department membership. Responsible teams and escalation recipients are displayed to clients, not access-control rules or email delivery addresses.
