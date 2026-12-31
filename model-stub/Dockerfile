FROM python:3.12-slim

WORKDIR /app
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt

COPY app.py .

ENV MODEL_VERSION=v1 \
    TASK_TYPE=binary \
    POSITIVE_LABEL=churn \
    NEGATIVE_LABEL=no_churn \
    BASE_LATENCY_MS=15 \
    LATENCY_JITTER_MS=10 \
    SEED=42

EXPOSE 8000
CMD ["uvicorn", "app:app", "--host", "0.0.0.0", "--port", "8000", "--workers", "1"]
