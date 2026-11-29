"""Informational microbenchmark; run on ARM hardware to establish production latency."""
import json
import platform
import statistics
import time
from crisis.model import empty_model, empty_baseline, features, partial_fit, anomaly_score, observe

if __name__ == '__main__':
    m={'noise_dbfs':-42.,'heart_rate_bpm':90.}
    x=features(m,600)
    state=empty_model()
    b=empty_baseline()
    for i in range(64):
        observe(b,m)
    update_times,score_times=[],[]
    for i in range(1100):
        start=time.perf_counter_ns()
        state=partial_fit(state,x,i%2)
        elapsed=(time.perf_counter_ns()-start)/1e6
        start=time.perf_counter_ns()
        anomaly_score(b,m); observe(b,m)
        score_elapsed=(time.perf_counter_ns()-start)/1e6
        if i>=100:
            update_times.append(elapsed); score_times.append(score_elapsed)
    def summary(values):
        return {'median_ms':statistics.median(values),'p95_ms':sorted(values)[int(len(values)*.95)]}
    print(json.dumps({'platform':platform.platform(),'machine':platform.machine(),
        'python':platform.python_version(),'samples':1000,
        'partial_fit':summary(update_times),'score_plus_observe':summary(score_times),
        'model_json_bytes':len(json.dumps(state,separators=(',',':')).encode()),
        'baseline_json_bytes':len(json.dumps(b,separators=(',',':')).encode())},indent=2))
