"""Assemble the historical isolated farmer probe. No client or network access."""
from pathlib import Path
import shutil
import subprocess
import sys
import tarfile


def patch(path, before, after):
    body = path.read_text(encoding="utf-8")
    if body.count(before) != 1:
        raise ValueError(f"Unrecognized fixture in {path}")
    path.write_text(body.replace(before, after), encoding="utf-8")


here = Path(__file__).resolve().parent
repo = here.parents[2]
if len(sys.argv) != 2:
    raise SystemExit("Pass a new directory outside the project")
target = Path(sys.argv[1]).resolve()
if target.is_relative_to(repo):
    raise SystemExit("Use an external directory")
target.mkdir()
baseline = "7b227250cfefa7e5a49a841e736047f734747a18"
with subprocess.Popen(["git", "archive", baseline], stdout=subprocess.PIPE, cwd=repo) as command:
    with tarfile.open(fileobj=command.stdout, mode="r|") as archive:
        archive.extractall(target, filter="data")
    if command.wait():
        raise SystemExit("The historical test commit is missing")

base = Path("io/github/resetsai/witherstorm")
show = target / "src/flexShowcase/java" / base / "flex"
show.mkdir(parents=True, exist_ok=True)
shutil.copyfile(here / "FarmWitness.java", show / "FarmWitness.java")
move = target / "src/flex/java" / base / "flex/mixin/EntityMovement.java"
resolve = "FlexBodies.collide((Entity)(Object)this,before)"
patch(move, resolve, f"io.github.resetsai.witherstorm.flex.FarmWitness.resolve((Entity)(Object)this,{resolve})")
director = target / "src/showcase/java" / base / "showcase/ShowcaseDirector.java"
decl = "private static int waitingGuest;"
patch(director, decl, decl + "\n    private static int farmPoll;")
wait = 'case "wait" -> delay = Integer.parseInt(args[1]);'
patch(director, wait,
      'case "farmwait" -> {if (++farmPoll>870) mc.stop();else if '
      '(!io.github.resetsai.witherstorm.flex.FarmWitness.done) {cursor--;delay=5;}}\n                ' + wait)
run = target / "run/flex-showcase"
run.mkdir(parents=True, exist_ok=True)
shutil.copyfile(here / "director.txt", run / "director.txt")
print(f"Prepared a disposable project at {target}")
