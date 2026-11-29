import copy
import json
import math
import numpy as np
import pytest
from sklearn.linear_model import SGDClassifier
from crisis.model import *


def test_serialization_continues_exactly_like_live_sklearn():
    live = SGDClassifier(loss='log_loss', penalty='l2', alpha=0.0001,
                         learning_rate='constant', eta0=0.02, average=False,
                         shuffle=False, random_state=0)
    state = empty_model()
    for i in range(50):
        x = features({'noise_dbfs': -70+i, 'heart_rate_bpm': 60+i}, i*20)
        live.partial_fit([x], [i % 2], classes=[0, 1])
        state = partial_fit(json.loads(json.dumps(state)), x, i % 2)
        np.testing.assert_allclose(state['coef'], live.coef_[0], rtol=0, atol=1e-14)
        assert state['intercept'] == pytest.approx(live.intercept_[0], abs=1e-14)
        assert state['t'] == live.t_
    assert state['ready']
    assert predict(state,x) == pytest.approx(live.predict_proba([x])[0,1])
    assert len(json.dumps(state)) < 2048


def test_cold_start_missing_and_constant_baseline():
    b = empty_baseline()
    for _ in range(19):
        observe(b, {'noise_dbfs': -60})
    assert anomaly_score(b, {'noise_dbfs': -10})['score'] is None
    observe(b, {'noise_dbfs': -60})
    assert not anomaly_score(b, {})['alert']
    assert anomaly_score(b, {'noise_dbfs': -30})['score'] == 10
    assert not anomaly_score(b, {'noise_dbfs': -60})['alert']
    # Missing is different from an actual zero.
    assert features({}, 0)[2] == 0
    assert features({}, 0)[6] == 1
    assert features({'noise_dbfs':0}, 0)[6] == 0


def test_ring_matches_reference_with_missing_metrics():
    b, rows = empty_baseline(), []
    for i in range(1000):
        m = {'noise_dbfs': None if i % 3 == 0 else -50+i%20,
             'heart_rate_bpm': 60+i%50}
        observe(b, m)
        rows = (rows + [m])[-64:]
        assert len(b['rows']) <= 64
        for j, key in enumerate(METRICS):
            values = [r[key] for r in rows if r.get(key) is not None]
            assert b['count'][j] == len(values)
            assert b['sums'][j] == pytest.approx(sum(values))
            assert b['squares'][j] == pytest.approx(sum(v*v for v in values))


def test_one_class_does_not_enable_prediction():
    state = empty_model()
    for _ in range(30):
        state = partial_fit(state, features({}, 720), 1)
    assert not state['ready']
    assert predict(state, features({}, 720)) is None
