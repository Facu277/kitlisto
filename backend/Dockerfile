# Imagen del backend para despliegue (Render u otro host con Docker). Perfil demo: solo proveedores fake.
# Compilación: las pruebas no corren aquí (usan Testcontainers); se ejecutan antes, en local o CI.
FROM eclipse-temurin:25-jdk AS build
WORKDIR /src
# El wrapper de Maven necesita curl y unzip para bajar la versión fijada (y verificar su SHA-256).
RUN apt-get update && apt-get install -y --no-install-recommends curl unzip && rm -rf /var/lib/apt/lists/*
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
# Normaliza fin de línea (copias de trabajo en Windows con CRLF rompen la verificación SHA del wrapper).
RUN sed -i "s/\r$//" mvnw .mvn/wrapper/maven-wrapper.properties && chmod +x mvnw \
    && ./mvnw -B -q dependency:go-offline
COPY src/ src/
RUN ./mvnw -B -q -DskipTests package && cp target/*.jar /src/app.jar

FROM eclipse-temurin:25-jre
WORKDIR /app
RUN useradd --system --uid 10001 kitlisto
COPY --from=build /src/app.jar app.jar
USER kitlisto
ENV SPRING_PROFILES_ACTIVE=demo \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
