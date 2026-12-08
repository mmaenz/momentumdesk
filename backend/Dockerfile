# Backend image, two targets in one file:
#
#   docker build -t momentumdesk-backend:native backend                  release (default): GraalVM native image
#   docker build --target jvm -t momentumdesk-backend:jvm backend        test: the jar on a small JRE, builds fast
#
# docker compose: BACKEND_BUILD=native (default) or jvm picks the target (see docker-compose.yml).
# Only the stages the chosen target needs are built.

# ---- Maven: downloaded from Maven Central, checked against the pinned SHA-512 (the repository has no Maven wrapper).
# To update: change MAVEN_VERSION and MAVEN_SHA512 (from …/apache-maven-<version>-bin.tar.gz.sha512 on Maven Central).
FROM ghcr.io/graalvm/jdk-community:25 AS maven
ARG MAVEN_VERSION=3.9.16
ARG MAVEN_SHA512=831a8591fe20c8243b1dbe7d71e3244f31d1665b0804b2e825e38cbbe5ce0cafb8338851f90780735568773e0a6cd07bbec107cda0b896b008b861075358b6f6
RUN curl -fsSLo /tmp/maven.tar.gz \
      "https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/${MAVEN_VERSION}/apache-maven-${MAVEN_VERSION}-bin.tar.gz" \
 && echo "${MAVEN_SHA512}  /tmp/maven.tar.gz" | sha512sum -c - \
 && mkdir /opt/maven && tar -xzf /tmp/maven.tar.gz -C /opt/maven --strip-components=1 && rm /tmp/maven.tar.gz

# ---- test image: jar on a small JRE (built with the GraalVM JDK, runs on Temurin 25 JRE, Alpine) ----------
FROM ghcr.io/graalvm/jdk-community:25 AS build-jvm
COPY --from=maven /opt/maven /opt/maven
ENV PATH=/opt/maven/bin:$PATH
WORKDIR /src
COPY pom.xml aot-jar.properties ./
RUN mvn -B -q dependency:go-offline || true
COPY src src
RUN mvn -B -q -DskipTests package

# ~200 MB instead of ~765 MB for the full GraalVM JDK. Memory: the app needs ~50 MB of heap; without limits the JVM
# reserves 75 % of the host's RAM, uses G1 and one JIT thread per core. JAVA_OPTS overrides the defaults below.
FROM eclipse-temurin:25-jre-alpine AS jvm
RUN adduser -S -D -H -u 10001 app
COPY --from=build-jvm /src/target/momentum-desk.jar /app/app.jar
USER app
EXPOSE 8080
ENV JAVA_OPTS="-Xmx192m -Xss512k -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -XX:CICompilerCount=1 \
-XX:ReservedCodeCacheSize=48m -XX:MaxMetaspaceSize=128m -XX:+UseCompactObjectHeaders -XX:+ExitOnOutOfMemoryError"
HEALTHCHECK --interval=15s --timeout=5s --start-period=40s --retries=5 \
  CMD wget -q -O - http://127.0.0.1:8080/health | grep -q '"UP"'
# sh -c so JAVA_OPTS is expanded; "$@" passes the setup / users commands through
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar \"$@\"", "momentum-desk"]

# ---- release image: GraalVM native image (several minutes, ~6 GB RAM to build; instant start) -------
FROM ghcr.io/graalvm/native-image-community:25 AS build-native
COPY --from=maven /opt/maven /opt/maven
ENV PATH=/opt/maven/bin:$PATH
WORKDIR /src
COPY pom.xml aot-native-image.properties ./
RUN mvn -B -q -Dpackaging=native-image dependency:go-offline || true
COPY src src
RUN mvn -B -DskipTests -Dpackaging=native-image package \
 && cp target/momentum-desk /momentum-desk

# last stage = the default target of a plain "docker build"
FROM debian:bookworm-slim AS native
RUN apt-get update && apt-get install -y --no-install-recommends ca-certificates tzdata \
 && rm -rf /var/lib/apt/lists/* \
 && useradd --system --uid 10001 app
COPY --from=build-native /momentum-desk /app/momentum-desk
USER app
EXPOSE 8080
HEALTHCHECK --interval=15s --timeout=5s --start-period=20s --retries=5 \
  CMD bash -c 'exec 3<>/dev/tcp/127.0.0.1/8080 && printf "GET /health HTTP/1.0\r\n\r\n" >&3 && grep -q "\"UP\"" <&3'
ENTRYPOINT ["/app/momentum-desk"]
