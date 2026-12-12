# Imagen de la aplicación (arquitectura 9.3). Las dos bases van fijadas por
# digest. En el repo privado se construye en Cloud Build, nunca con --source
# desde un portátil. Las de Docker Hub se
# bajan del espejo de Google: Docker Hub limita las descargas anónimas y
# devolvió 429 el 18/10/2026.

# Compila el jar. Sin tests: ese commit ya pasó mvn verify en el CI, con los de
# Firestore contra el emulador.
FROM mirror.gcr.io/library/maven:3.9.16-eclipse-temurin-21-noble@sha256:99e61abcff91a9b1333463bd8451fb18495d6eba9250ac66a338b518f8278320 AS build
WORKDIR /src
COPY pom.xml .
COPY src ./src
RUN mvn -B -ntp -Dmaven.test.skip=true package \
    && cp target/whatsapp-ai-assistant-*.jar /app.jar

# Solo Java, sin shell ni gestor de paquetes, y con un usuario sin privilegios
# (65532). java21-debian13 es la única variante que se sigue actualizando.
FROM gcr.io/distroless/java21-debian13:nonroot@sha256:b22857e939bd95abd69d9d747f0421a274f9f70855ecfc335f7d97f6eeef578d
COPY --from=build /app.jar /app/app.jar
# El heap, en proporción a la memoria de Cloud Run; si se queda sin memoria, la
# instancia se cae y Cloud Run arranca otra, en vez de quedarse a medias.
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=60 -XX:+ExitOnOutOfMemoryError"
EXPOSE 8080
CMD ["/app/app.jar"]
