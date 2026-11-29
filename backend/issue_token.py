"""Run on the trusted backend only: python issue_token.py PATIENT_UUID"""
import os
import sys
import time
from crisis.auth import issue_token

if __name__ == '__main__':
    secret = os.environ['CRISIS_TOKEN_SECRET'].encode()
    if len(secret) < 32:
        raise ValueError('Secret too short')
    print(issue_token(secret, sys.argv[1], int(time.time()) + 30 * 86400))
