FROM python:3.11-slim AS build
WORKDIR /app
COPY requirements.txt ./
# Runtime packages only: everything above the testing and tooling section.
RUN python -m venv /opt/venv \
    && sed '/^# Testing & tooling/,$d' requirements.txt > runtime-requirements.txt \
    && /opt/venv/bin/pip install --no-cache-dir -r runtime-requirements.txt \
    && /opt/venv/bin/pip uninstall -y setuptools wheel pip

FROM python:3.11-slim
# Drop the base image's packaging tools, including the copies bundled with ensurepip.
RUN python -m pip uninstall -y setuptools wheel pip \
    && rm -rf /usr/local/lib/python3.11/ensurepip
WORKDIR /app
COPY --from=build /opt/venv /opt/venv
COPY main.py models.py ./
ENV PATH="/opt/venv/bin:$PATH" \
    PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1
USER 10001:10001
EXPOSE 8082
CMD ["uvicorn", "main:app", "--host", "0.0.0.0", "--port", "8082"]
