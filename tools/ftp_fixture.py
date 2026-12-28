"""Read-only synthetic FTP fixture, loopback only. Requires pyftpdlib."""
import sys
from pathlib import Path
from pyftpdlib.authorizers import DummyAuthorizer
from pyftpdlib.handlers import FTPHandler
from pyftpdlib.servers import FTPServer
root=Path(sys.argv[1]).resolve()
auth=DummyAuthorizer();auth.add_user("fixture","fixture-password",str(root),perm="elr")
FTPHandler.authorizer=auth
FTPServer(("127.0.0.1",12221),FTPHandler).serve_forever()
