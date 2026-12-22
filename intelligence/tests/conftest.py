import pytest

from forgeflow_intel.anomaly.training import TrainingConfig, run_training
from forgeflow_intel.telemetry.simulator import SimulationConfig

SMALL = TrainingConfig(simulation=SimulationConfig(n_machines=6, days=24, seed=11,
                                                   mean_days_between_faults=6.0))


@pytest.fixture(scope="session")
def small_config():
    return SMALL


@pytest.fixture(scope="session")
def training_result():
    return run_training(SMALL)
