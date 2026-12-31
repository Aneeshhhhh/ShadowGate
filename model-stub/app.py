import asyncio
import hashlib
import json
import os
import random
from typing import Any

from fastapi import FastAPI, HTTPException
from pydantic import BaseModel, Field

MODEL_VERSION = os.getenv("MODEL_VERSION", "v1")
TASK_TYPE = os.getenv("TASK_TYPE", "binary").lower()
POSITIVE_LABEL = os.getenv("POSITIVE_LABEL", "churn")
NEGATIVE_LABEL = os.getenv("NEGATIVE_LABEL", "no_churn")
BASE_LATENCY_MS = float(os.getenv("BASE_LATENCY_MS", "15"))
LATENCY_JITTER_MS = float(os.getenv("LATENCY_JITTER_MS", "10"))
SEED = int(os.getenv("SEED", "42"))

app = FastAPI(title=f"ShadowGate Model Stub ({MODEL_VERSION})")

chaos_state: dict[str, float] = {
    "artificial_delay_ms": 0.0,
    "error_rate": 0.0,
    "drift_bias": 0.0,
}


class PredictRequest(BaseModel):
    features: dict[str, Any]


class ChaosConfig(BaseModel):
    artificial_delay_ms: float | None = Field(default=None, ge=0.0, le=30000.0)
    error_rate: float | None = Field(default=None, ge=0.0, le=1.0)
    drift_bias: float | None = Field(default=None, ge=-1.0, le=1.0)


def _stable_score(features: dict[str, Any]) -> float:
    canonical = json.dumps(features, sort_keys=True, separators=(",", ":"), default=str)
    digest = hashlib.sha256(canonical.encode("utf-8")).digest()
    h = int.from_bytes(digest[:8], "big")
    rng = random.Random(h ^ SEED)
    base = rng.random()
    # Slight deterministic shift for v2 so agreement is ~85-95%
    if MODEL_VERSION != "v1":
        base = min(1.0, max(0.0, base + (rng.random() - 0.5) * 0.16))
    return min(1.0, max(0.0, base + chaos_state["drift_bias"]))


@app.get("/health")
async def health() -> dict[str, str]:
    return {"status": "ok", "model_version": MODEL_VERSION}


@app.post("/predict")
async def predict(req: PredictRequest) -> dict[str, Any]:
    delay_ms = BASE_LATENCY_MS + random.uniform(0, LATENCY_JITTER_MS) + chaos_state["artificial_delay_ms"]
    if delay_ms > 0:
        await asyncio.sleep(delay_ms / 1000.0)

    if chaos_state["error_rate"] > 0 and random.random() < chaos_state["error_rate"]:
        raise HTTPException(status_code=500, detail={"error": "chaos"})

    score = _stable_score(req.features)
    if TASK_TYPE == "regression":
        return {"model_version": MODEL_VERSION, "prediction": round(score * 1000.0, 2)}

    label = POSITIVE_LABEL if score >= 0.5 else NEGATIVE_LABEL
    return {
        "model_version": MODEL_VERSION,
        "prediction": label,
        "probabilities": {
            POSITIVE_LABEL: round(score, 6),
            NEGATIVE_LABEL: round(1.0 - score, 6),
        },
    }


@app.get("/admin/chaos")
async def get_chaos() -> dict[str, float]:
    return dict(chaos_state)


@app.post("/admin/chaos")
async def set_chaos(cfg: ChaosConfig) -> dict[str, float]:
    if cfg.artificial_delay_ms is not None:
        chaos_state["artificial_delay_ms"] = cfg.artificial_delay_ms
    if cfg.error_rate is not None:
        chaos_state["error_rate"] = cfg.error_rate
    if cfg.drift_bias is not None:
        chaos_state["drift_bias"] = cfg.drift_bias
    return dict(chaos_state)


@app.post("/admin/chaos/reset")
async def reset_chaos() -> dict[str, float]:
    chaos_state["artificial_delay_ms"] = 0.0
    chaos_state["error_rate"] = 0.0
    chaos_state["drift_bias"] = 0.0
    return dict(chaos_state)
