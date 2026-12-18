"""Build the Android client for this receiver using the installed Android SDK. No network or Gradle."""
from pathlib import Path
import sys, os, subprocess, json, zipfile, secrets, tempfile, shutil
root=Path(__file__).resolve().parent
local=Path(os.environ["LOCALAPPDATA"])
sdk=Path(os.environ.get('ANDROID_HOME',local/'Android/Sdk'))
tools=sdk/'build-tools/36.0.0'
platform=sdk/'platforms/android-36/android.jar'
jdk=Path(os.environ['ProgramFiles'])/'Android/Android Studio/jbr/bin'
receiver=local/'PhoneInbox'
cfg=json.loads((receiver/'config.json').read_text(encoding='utf-8-sig'))
keys=local/'PhoneInboxSigning'
def run(*args,**kw):
    p=subprocess.run(list(map(str,args)),capture_output=True,creationflags=subprocess.CREATE_NO_WINDOW,**kw)
    print((p.stdout+p.stderr).decode(errors='replace').encode('ascii','replace').decode(),end='')
    if p.returncode: raise SystemExit(p.returncode)
def signing_key():
    if not keys.exists():
        keys.mkdir()
        user=subprocess.check_output(['whoami','/user','/fo','csv','/nh'],text=True).strip().split(',')[-1].strip('"')
        run('icacls',keys,'/inheritance:r','/grant:r','*'+user+':(OI)(CI)F','*S-1-5-18:(OI)(CI)F')
        (keys/'pass').write_text(secrets.token_hex(32))
    if not (keys/'inbox.p12').exists():
        run(jdk/'keytool.exe','-genkeypair','-keystore',keys/'inbox.p12','-storepass:file',keys/'pass','-alias','phoneinbox',
            '-keyalg','RSA','-keysize','3072','-validity','10000','-dname','CN=Phone Inbox local signing')
def build(work):
    dest=receiver/'PhoneInbox.apk'
    res=work/'res'
    shutil.copytree(root/'res',res)
    (res/'raw').mkdir()
    shutil.copyfile(receiver/'cert.pem',res/'raw/receiver.pem')
    run(tools/'aapt2.exe','compile','--dir',res,'-o',work/'assets.zip')
    generated=work/'generated'
    generated.mkdir()
    run(tools/'aapt2.exe','link','-o',work/'base.apk','--manifest',root/'AndroidManifest.xml','-I',platform,'--java',generated,work/'assets.zip')
    classes=work/'classes'
    classes.mkdir()
    origin='https://'+cfg['ip']+':'+str(cfg['port'])
    (generated/'Receiver.java').write_text('package local.phoneinbox; final class Receiver {static final String ORIGIN='+json.dumps(origin)+';}')
    run(jdk/'javac.exe','-encoding','UTF-8','-source','8','-target','8','-Xlint:-options','-bootclasspath',str(tools/'core-lambda-stubs.jar')+os.pathsep+str(platform),
        '-classpath',platform,'-d',classes,*root.glob('*.java'),*generated.rglob('*.java'))
    jar=work/'code.jar'
    with zipfile.ZipFile(jar,'w',zipfile.ZIP_DEFLATED) as z:
        for f in classes.rglob('*.class'): z.write(f,f.relative_to(classes))
    run(jdk/'java.exe','-cp',tools/'lib/d8.jar','com.android.tools.r8.D8','--min-api','26','--lib',platform,'--output',work,jar)
    with zipfile.ZipFile(work/'base.apk','a',zipfile.ZIP_DEFLATED) as z: z.write(work/'classes.dex','classes.dex')
    run(tools/'zipalign.exe','-f','4',work/'base.apk',work/'aligned.apk')
    signer=[jdk/'java.exe','-jar',tools/'lib/apksigner.jar']
    run(*signer,'sign','--ks',keys/'inbox.p12','--ks-pass','file:'+str(keys/'pass'),'--v4-signing-enabled','false','--out',dest,work/'aligned.apk')
    run(*signer,'verify','--verbose',dest)
    print(dest,dest.stat().st_size,'bytes')
if __name__=='__main__':
    signing_key()
    with tempfile.TemporaryDirectory() as folder:build(Path(folder))
