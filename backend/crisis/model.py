"""Fixed feature contract shared with CrisisMath.kt. No history rebuilds."""
import math
import numpy as np
from sklearn.linear_model import SGDClassifier

METRICS = ('noise_dbfs', 'heart_rate_bpm', 'hrv_rmssd_ms', 'steps_5min')
CENTERS = (-45., 80., 50., 100.)
SCALES = (30., 40., 50., 100.)
FLOORS = (3., 5., 5., 10.)
WINDOW = 64
MIN_HISTORY = 20
FEATURE_NAMES = ['hour_sin', 'hour_cos'] + list(METRICS) + [m + '_missing' for m in METRICS]


def features(metrics: dict, minute_of_day: int) -> list[float]:
    angle = 2 * math.pi * minute_of_day / 1440
    values = [metrics.get(k) for k in METRICS]
    return [math.sin(angle), math.cos(angle)] + [
        0. if v is None else max(-3., min(3., (v-c)/s))
        for v, c, s in zip(values, CENTERS, SCALES)
    ] + [float(v is None) for v in values]


def empty_model() -> dict:
    return dict(schema_version=1, feature_names=FEATURE_NAMES, coef=[0.]*10,
                intercept=0., t=1., version=0, label_counts=[0, 0], ready=False)


def partial_fit(state: dict, x: list[float], label: int) -> dict:
    """Exactly one sample/epoch; restore only bounded numeric state, never pickle."""
    if state['schema_version'] != 1 or len(x) != 10 or label not in (0, 1):
        raise ValueError('Unsupported model/features/label')
    estimator = SGDClassifier(loss='log_loss', penalty='l2', alpha=0.0001,
                              learning_rate='constant', eta0=0.02,
                              average=False, shuffle=False, random_state=0)
    if state['version']:
        estimator.classes_ = np.array([0, 1])
        estimator.coef_ = np.array([state['coef']], dtype=np.float64)
        estimator.intercept_ = np.array([state['intercept']], dtype=np.float64)
        estimator.t_ = state['t']
        estimator.n_features_in_ = 10
    estimator.partial_fit(np.asarray([x]), np.array([label]), classes=np.array([0, 1]))
    counts = state['label_counts'].copy()
    counts[label] += 1
    return dict(schema_version=1, feature_names=FEATURE_NAMES,
                coef=estimator.coef_[0].tolist(), intercept=float(estimator.intercept_[0]),
                t=float(estimator.t_), version=state['version'] + 1,
                label_counts=counts, ready=sum(counts) >= 20 and min(counts) >= 5)


def predict(state: dict, x: list[float]) -> float | None:
    if not state['ready']:
        return None
    z = max(-40., min(40., sum(w*v for w, v in zip(state['coef'], x)) + state['intercept']))
    return 1. / (1. + math.exp(-z))


def empty_baseline() -> dict:
    return dict(rows=[], next=0, count=[0]*4, sums=[0.]*4, squares=[0.]*4)


def anomaly_score(baseline: dict, metrics: dict) -> dict:
    """Score BEFORE learning. Missing metrics are neither zero nor evidence."""
    z = []
    for i, key in enumerate(METRICS):
        value, n = metrics.get(key), baseline['count'][i]
        if value is None or n < MIN_HISTORY:
            continue
        mean = baseline['sums'][i] / n
        variance = max(0., (baseline['squares'][i] - n * mean * mean) / (n - 1))
        z.append(min(10., abs(value - mean) / max(FLOORS[i], math.sqrt(variance))))
    score = math.sqrt(sum(v*v for v in z) / len(z)) if z else None
    return dict(score=score, eligible=len(z), alert=score is not None and score >= 3.)


def observe(baseline: dict, metrics: dict) -> dict:
    """Bounded ring buffer; O(d), including removing the oldest observation."""
    row = [metrics.get(k) for k in METRICS]
    index = baseline['next']
    if len(baseline['rows']) < WINDOW:
        baseline['rows'].append(row)
    else:
        old = baseline['rows'][index]
        for i, v in enumerate(old):
            if v is not None:
                baseline['count'][i] -= 1
                baseline['sums'][i] -= v
                baseline['squares'][i] -= v*v
        baseline['rows'][index] = row
    for i, v in enumerate(row):
        if v is not None:
            baseline['count'][i] += 1
            baseline['sums'][i] += v
            baseline['squares'][i] += v*v
    baseline['next'] = (index + 1) % WINDOW
    return baseline
