"""Placeholder for usb4a, which Meshmo does not ship.

The upstream Android RNode interface only imports ``usb4a.usb`` on its USB serial
path. Meshmo does not use that path: a future USB transport plugs in as another
Kotlin stream behind meshmo_rnode.KotlinStream.
"""
