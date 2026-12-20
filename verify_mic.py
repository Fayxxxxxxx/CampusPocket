from pathlib import Path
import tempfile,subprocess
p=Path(__file__).parent/"source/app/src/main/java/dev/campuspocket/app/ListeningMicGate.java"
with tempfile.TemporaryDirectory() as d:
 f=Path(d)/"MicTest.java"
 f.write_text("""package dev.campuspocket.app;
class MicTest {
 public static void main(String[] args) {
  ListeningMicGate g=new ListeningMicGate();
  g.begin(0);
  assert g.check(0,true,false)==0;
  assert g.check(1499,true,false)==0;
  assert g.check(1500,true,false)==1;
  g.begin(0);
  assert g.check(1750,false,true)==0;
  assert g.check(2399,false,true)==0;
  assert g.check(2400,false,true)==1;
  g.begin(0);
  assert g.check(900,true,false)==0;
  assert g.check(1600,false,false)==0;
  assert g.check(6001,false,false)==2;
  assert !g.visible(2622,2691,2772);
  assert g.visible(2180,2250,2772);
  System.out.println("PASS 11 mic gate");
 }
}""",encoding="utf8")
 subprocess.run(["javac","-encoding","utf8","-d",d,str(f),str(p)],check=True)
 subprocess.run(["java","-ea","-cp",d,"dev.campuspocket.app.MicTest"],check=True)
