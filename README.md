# Textile Management Backend

Spring Boot REST API and PostgreSQL persistence for the textile management application.

The backend depends on `com.aarudh:textile-management-commons:0.0.1-SNAPSHOT`. Install the commons project locally first:

```bash
cd ../textile-management-commons
mvn install
cd ../textile-management-backend
mvn test
```

Start the API with:

```bash
mvn spring-boot:run
```

The API uses `/api/v1` and listens on port `8080` by default. Configure PostgreSQL with `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, and `SPRING_DATASOURCE_PASSWORD`. Set `FILE_STORAGE_LOCATION` to the writable directory used for uploaded documents.
