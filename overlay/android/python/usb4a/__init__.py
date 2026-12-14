"""Placeholder for usb4a, which Meshmo does not ship.

The upstream Android RNode interface only imports ``usb4a.usb`` on its USB serial
path. Meshmo never takes that path: the radio's bytes come from a Kotlin stream
(meshmo_rnode.KotlinStream).
"""
