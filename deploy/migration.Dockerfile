FROM maven:3.9-eclipse-temurin-17
ENV MAVEN_OPTS="-Xmx512m -XX:ActiveProcessorCount=1"
WORKDIR /migration
COPY backend/pom.xml .
RUN mvn -B -q dependency:go-offline
COPY backend/src/main/resources/db/migration ./src/main/resources/db/migration
COPY deploy/migration-container.sh /migration/run.sh
ENTRYPOINT ["/bin/sh", "/migration/run.sh"]
