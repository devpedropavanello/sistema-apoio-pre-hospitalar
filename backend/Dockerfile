FROM eclipse-temurin:25.0.5.1_2-jdk-noble@sha256:92587adbac1fd834b99eec8f7730ea84cd31e950f298655c43097f156a5583ca AS build

RUN sed -i 's|http://|https://|g' /etc/apt/sources.list.d/ubuntu.sources \
    && apt-get update \
    && apt-get install --yes --no-install-recommends unzip \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /build

COPY mvnw ./
COPY .mvn/wrapper/maven-wrapper.properties .mvn/wrapper/maven-wrapper.properties
COPY pom.xml ./
COPY src/main src/main

RUN --mount=type=cache,target=/root/.m2 \
    ./mvnw -B -ntp -Dmaven.test.skip=true package \
    && cp target/pre-hospitalar-api-0.0.1-SNAPSHOT.jar /build/app.jar


FROM eclipse-temurin:25.0.5.1_2-jre-noble@sha256:e7c82c0971967388515e64f063e4dd5a162c5250991ba514a3f33d2146037185 AS runtime

ENV TZ=UTC \
    SERVER_ADDRESS=0.0.0.0

RUN groupadd --system --gid 10001 app \
    && useradd --system --uid 10001 --gid 10001 --no-create-home --home-dir /app --shell /usr/sbin/nologin app

WORKDIR /app

COPY --from=build --chown=root:root --chmod=0444 /build/app.jar /app/app.jar

USER 10001:10001

EXPOSE 8080

ENTRYPOINT ["java"]
CMD ["-jar", "/app/app.jar"]
