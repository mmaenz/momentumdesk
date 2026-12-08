# Interactive Brokers Client Portal Web API gateway. The gateway-manager runs one container of this image per
# signed-in user; users log in through "Log in to IBKR" in the app (nginx login port), never directly.

# download + patch in a throwaway stage, so curl/unzip do not end up in the image
FROM debian:bookworm-slim AS fetch
RUN apt-get update && apt-get install -y --no-install-recommends ca-certificates curl unzip && rm -rf /var/lib/apt/lists/*
WORKDIR /opt/gateway
RUN curl -fsSL -o gw.zip https://download2.interactivebrokers.com/portal/clientportal.gw.zip \
 && unzip -q gw.zip && rm gw.zip \
 # allow requests from the docker network (backend and nginx on the "ibkr" network)
 && sed -i 's/^\(\s*\)- 127.0.0.1/\1- 127.0.0.1\n\1- 172.*\n\1- 10.*/' root/conf.yaml

# Alpine JRE: ~180 MB instead of ~310 MB
FROM eclipse-temurin:17-jre-alpine
COPY --from=fetch /opt/gateway /opt/gateway
WORKDIR /opt/gateway
# small, single-user JVM: about 50 MB less than the defaults (G1, heap = 1/4 of the container limit, a JIT thread per
# core). JAVA_TOOL_OPTIONS is read by the java launcher that bin/run.sh starts.
ENV JAVA_TOOL_OPTIONS="-Xmx128m -Xss512k -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -XX:CICompilerCount=1 \
-XX:ReservedCodeCacheSize=32m -XX:MaxMetaspaceSize=96m -XX:+ExitOnOutOfMemoryError"
EXPOSE 5000
CMD ["sh", "bin/run.sh", "root/conf.yaml"]
