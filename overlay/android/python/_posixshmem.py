"""Placeholder for CPython's _posixshmem, which Python for Android does not have.

multiprocessing.resource_tracker imports it, and Python 3.13.16 loads that module before
it forks a process. Reticulum forks workers to compute the stamps of announces and
messages. They share no POSIX memory, so these functions are never called.
"""


def shm_open(path, flags, mode=0o777):
    raise NotImplementedError("POSIX shared memory is not available on Android")


def shm_unlink(path):
    raise NotImplementedError("POSIX shared memory is not available on Android")
