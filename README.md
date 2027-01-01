# Textile Management Backend

Spring Boot REST API and PostgreSQL persistence for the textile management application.

The backend depends on `com.aarudh:textile-management-commons:0.2.0`, published to GitHub Packages. Configure Maven credentials in `~/.m2/settings.xml` using server id `github` and a GitHub personal access token (classic) with `read:packages`. Keep the token out of source control, and ensure this repository has read access to the package.

```bash
mvn test
```

Start the API with:

```bash
mvn spring-boot:run
```

The API uses `/api/v1` and listens on port `8080` by default. Configure PostgreSQL with `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, and `SPRING_DATASOURCE_PASSWORD`. Set `FILE_STORAGE_LOCATION` to the writable directory used for uploaded documents.

Customer records are managed through `/api/v1/windows/customers`. A customer must have a name and at least one of email or phone; office address, shipping address, and GST number are optional.
