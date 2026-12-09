# NeqSim MCP Server — lightweight runtime image
# Provides thermodynamic calculations and process simulation via MCP (STDIO transport).
#
# Build:
#   docker build -t neqsim-mcp-server .
#
# Run (STDIO — for Claude Desktop, VS Code Copilot, Cursor, etc.):
#   docker run -i --rm neqsim-mcp-server
#
# NOTE: Build the uber-jar first:
#   cd .. && ./mvnw install -DskipTests -Dmaven.javadoc.skip=true
#   cd neqsim-mcp-server && ../mvnw package -DskipTests -Dmaven.javadoc.skip=true

FROM eclipse-temurin:21-jre-alpine

LABEL org.opencontainers.image.source="https://github.com/equinor/neqsim"
LABEL org.opencontainers.image.description="NeqSim MCP Server — rigorous thermodynamics for LLMs"
LABEL org.opencontainers.image.licenses="Apache-2.0"

RUN apk add --no-cache python3

WORKDIR /app

COPY target/neqsim-mcp-server-*-runner.jar /app/server.jar

# Kubernetes platforms (e.g. Equinor Radix) enforce runAsNonRoot and need a
# numeric UID to verify it — a root image is refused admission.
USER 1001:1001

# STDIO transport — stdin/stdout for JSON-RPC, stderr for logs.
# UTF-8 must be forced on the standard streams: JSON-RPC framing is UTF-8, but
# System.out follows the platform console encoding, so a non-UTF-8 default emits
# bytes that break a conforming MCP client mid-response.
ENTRYPOINT ["java", "-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8", \
            "-jar", "/app/server.jar"]
