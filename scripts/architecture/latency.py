"""Run from repository root. Uses a loopback-only Agent and a fresh SQLite database."""
import os, socket, subprocess, sys, time, shutil
from tempfile import TemporaryDirectory
from pathlib import Path
root = Path(__file__).resolve().parents[2]
env = {k:v for k,v in os.environ.items() if not k.startswith(('SMARTMAIL_', 'SPRING_'))}
env.update(SMARTMAIL_AGENT_PLUGIN_TOKEN='latency-test-only', SMARTMAIL_LLM_API_KEY='')
with socket.socket() as sock:
    sock.bind(('127.0.0.1',0))
    port = sock.getsockname()[1]
agent = subprocess.Popen([sys.executable,'-m','uvicorn','app.main:app','--host','127.0.0.1','--port',str(port)],
                         cwd=root/'agent',env=env)
try:
    for _ in range(100):
        if agent.poll() is not None:
            raise RuntimeError('Agent exited')
        try:
            with socket.create_connection(('127.0.0.1',port),timeout=.2):
                break
        except OSError:
            time.sleep(.1)
    else:
        raise TimeoutError('Agent did not start')
    with TemporaryDirectory(prefix='smail-run-') as tmp:
        build = Path(tmp)
        shutil.copy(root/'backend/pom.xml', build)
        shutil.copytree(root/'backend/src/main', build/'src/main')
        test = Path('src/test/java/com/smartmail/analysis/service/AnalysisLatencyIT.java')
        (build/test).parent.mkdir(parents=True)
        shutil.copy(root/'backend'/test,build/test)
        subprocess.run([shutil.which('mvn'),'-o','-Dtest=AnalysisLatencyIT',f'-Dlatency.port={port}','test'],
                       cwd=build,env=env,check=True)
        (root/'backend/target').mkdir(exist_ok=True)
        shutil.copy(build/'target/latency.csv',root/'backend/target/latency.csv')
finally:
    agent.terminate()
    agent.wait()
