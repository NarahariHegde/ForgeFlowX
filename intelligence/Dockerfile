FROM python:3.12-slim AS base
ENV PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1 PIP_DISABLE_PIP_VERSION_CHECK=1
WORKDIR /app
COPY pyproject.toml ./
COPY src ./src
RUN pip install --no-cache-dir .

# Test stage: `docker build --target test` fails the build when a test fails.
FROM base AS test
RUN pip install --no-cache-dir ".[test]"
COPY tests ./tests
RUN pytest

FROM base AS runtime
RUN useradd --create-home --uid 10001 forgeflow && mkdir /models && chown forgeflow /models
USER 10001:10001
ENV MODEL_REGISTRY_DIR=/models
ENTRYPOINT ["forgeflow-intel"]
CMD ["serve"]
