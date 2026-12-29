"""Curio: data pipeline, models and evaluation."""

import os

# Everything runs on this machine, and nothing about it is reported anywhere. These have to be set
# before the libraries load.
os.environ.setdefault("ORT_DISABLE_TELEMETRY", "1")
os.environ.setdefault("MLFLOW_DISABLE_TELEMETRY", "true")
os.environ.setdefault("MLFLOW_DISABLE_AGENT_HINT", "1")
