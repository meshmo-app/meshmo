"""Placeholder for pyjnius, which Meshmo does not ship.

RNS.Interfaces.Android.RNodeInterface checks that this module can be found before
it builds an interface. Meshmo supplies the RNode byte stream from Kotlin
(see meshmo_rnode.py), so nothing here is ever meant to run.
"""


def autoclass(name):
    raise NotImplementedError(f"pyjnius is not available in Meshmo (requested {name})")
