# Engineering Standards — Order Service

## Tech Stack & Build
- Java 21, Spring Boot (Gradle Groovy DSL), Spring Web, Spring Data JPA, Jakarta Validation, H2, Lombok.
- Run tests: `./gradlew test`
- Run full verification build: `./gradlew clean build`

## Package Structure (`com.example.orderservice`)
- `controller/` — REST controllers (`/api/v1/...`), request validation (`@Valid`), clean HTTP status codes.
- `service/` — Business logic interfaces and implementations.
- `repository/` — Spring Data JPA repositories.
- `domain/` — JPA `@Entity` classes.
- `dto/` — Immutable Java `record` types for request/response payloads.
- `exception/` — Custom exceptions + `@RestControllerAdvice` global exception handler returning `ProblemDetail`.

## Coding & Testing Rules
- Never expose JPA entities directly in REST controllers; always map to DTO records.
- Write unit tests (Mockito) for services and slice/integration tests (`@WebMvcTest` or `@SpringBootTest` + `MockMvc`) for controllers.
- Never hardcode secrets or credentials.
