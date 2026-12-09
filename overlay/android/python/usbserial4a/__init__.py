"""Placeholder for usbserial4a, which Meshmo does not ship.

RNS.Interfaces.Android.RNodeInterface requires this module to be importable and
keeps a reference to ``serial4a``. Meshmo replaces the transport in
meshmo_rnode.MeshmoRNodeInterface.open_port(), so ``serial4a`` is never called.
"""


class serial4a:
    @staticmethod
    def get_serial_port(*args, **kwargs):
        raise NotImplementedError("USB serial devices are not supported by Meshmo yet")
