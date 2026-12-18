import datetime as dt
import hashlib
import ipaddress
import json
import os
from pathlib import Path
import secrets
import shutil
import subprocess
import sys
import time

base = Path(__file__).resolve().parent
os.chdir(base)
cfg = json.loads(Path('config.json').read_text(encoding='utf-8-sig'))
url = f"https://{cfg['ip']}:{cfg['port']}/"

def initialize():
    from cryptography import x509
    from cryptography.hazmat.primitives import hashes, serialization
    from cryptography.hazmat.primitives.asymmetric import ec
    from PIL import Image, ImageDraw
    key = ec.generate_private_key(ec.SECP256R1())
    name = x509.Name([x509.NameAttribute(x509.NameOID.COMMON_NAME,'Phone Inbox')])
    now = dt.datetime.now(dt.timezone.utc)
    cert = (x509.CertificateBuilder().subject_name(name).issuer_name(name)
        .public_key(key.public_key()).serial_number(x509.random_serial_number())
        .not_valid_before(now-dt.timedelta(hours=1)).not_valid_after(now+dt.timedelta(days=365*3))
        .add_extension(x509.SubjectAlternativeName([x509.IPAddress(ipaddress.ip_address(cfg['ip']))]),False)
        .add_extension(x509.BasicConstraints(ca=False,path_length=None),True)
        .add_extension(x509.ExtendedKeyUsage([x509.ExtendedKeyUsageOID.SERVER_AUTH]),False)
        .sign(key,hashes.SHA256()))
    with open('key.pem','xb') as f:
        f.write(key.private_bytes(serialization.Encoding.PEM,serialization.PrivateFormat.PKCS8,serialization.NoEncryption()))
    Path('cert.pem').write_bytes(cert.public_bytes(serialization.Encoding.PEM))
    Path('fingerprint.txt').write_text(cert.fingerprint(hashes.SHA256()).hex(':').upper())
    image=Image.new('RGB',(256,256),'#2657da')
    draw=ImageDraw.Draw(image)
    draw.rounded_rectangle((38,70,218,202),radius=23,fill='white')
    draw.rounded_rectangle((38,49,120,107),radius=17,fill='white')
    draw.line([(128,171),(128,106)],fill='#2657da',width=17)
    draw.line([(91,139),(128,102),(165,139)],fill='#2657da',width=17,joint='curve')
    image.save('icon.png')
    image.save('icon.ico')
    Path('devices').mkdir(exist_ok=True)

def status():
    try:
        data=json.loads(Path('status.json').read_text())
        if abs(time.time()-data['time']/1000)<7:
            return data['status']
    except (OSError,ValueError):
        pass
    return 'Stopped'

def start():
    Path('stop').unlink(missing_ok=True)
    subprocess.Popen([cfg['node'],str(base/'receiver.cjs')], cwd=base,
        creationflags=subprocess.CREATE_NO_WINDOW,stdin=subprocess.DEVNULL,
        stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)

def ticket():
    code=f'{secrets.randbelow(10**12):012d}'
    temp=Path('ticket-'+secrets.token_hex(8))
    temp.write_text(json.dumps(dict(hash=hashlib.sha256(code.encode()).hexdigest(),until=int(time.time()*1000)+900000)))
    temp.replace('ticket.json')
    return code

def revoke():
    Path('ticket.json').unlink(missing_ok=True)
    for item in Path('devices').iterdir():
        if len(item.name)==64 and item.is_file():
            item.unlink()

def panel():
    import tkinter as tk
    from tkinter import messagebox
    import segno, io, base64
    root=tk.Tk()
    root.title('Phone Inbox')
    root.iconbitmap(str(base/'icon.ico'))
    root.configure(bg='white',padx=24,pady=16)
    def label(text,size=11,bold=False):
        el=tk.Label(root,text=text,font=('Segoe UI',size,'bold' if bold else 'normal'),fg='#152340',bg='white')
        el.pack()
        return el
    label('Pair a phone',18,True)
    state=label('')
    qr=label('')
    label(url,12,True)
    digits=label('',18,True)
    expiry=label('')
    label('Scan in Brave or open the address and enter the code.\nCheck the certificate SHA-256 before proceeding.',10)
    fp=Path('fingerprint.txt').read_text()
    label(fp[:47]+'\n'+fp[48:],9,True)
    def refresh():
        code=ticket()
        buf=io.BytesIO()
        segno.make(url+'#'+code,error='m',micro=False).save(buf,kind='png',scale=5)
        qr.image=tk.PhotoImage(data=base64.b64encode(buf.getvalue()))
        qr.config(image=qr.image)
        digits.config(text='  '.join(code[i:i+4] for i in range(0,12,4)))
        expiry.config(text='One use · expires at '+time.strftime('%H:%M:%S',time.localtime(time.time()+900)))
        root.current=hashlib.sha256(code.encode()).hexdigest()
    def update():
        state.config(text=status())
        try:
            info=json.loads(Path('ticket.json').read_text())
            valid=info['hash']==root.current and info['until']>time.time()*1000
        except (OSError,ValueError):
            valid=False
        if not valid:
            digits.config(text='Code no longer active')
            qr.config(image='')
            expiry.config(text='Use New code for another device.')
        root.after(1500,update)
    def forget():
        if messagebox.askyesno('Forget devices','Require every browser to pair again?'):
            revoke()
            refresh()
    def remove():
        if not messagebox.askyesno('Remove Phone Inbox','Stop and remove the receiver, shortcuts and pairings? Your saved files will stay where they are.'):
            return
        Path('stop').touch()
        for _ in range(100):
            if not Path('status.json').exists(): break
            time.sleep(.1)
        if status()!='Stopped':
            messagebox.showerror('Removal paused','The receiver is still stopping. Try again shortly.')
            return
        if base != Path(os.environ['LOCALAPPDATA'])/'PhoneInbox':
            raise RuntimeError('Unexpected installation path')
        for item in cfg['links']:
            Path(item).unlink(missing_ok=True)
        root.destroy()
        os.chdir(base.parent)
        shutil.rmtree(base)
    for row in [[('New code',refresh),('Open folder',lambda:os.startfile(cfg['inbox'])),('Restart if stopped',start)],
                [('Forget all devices',forget),('Remove Phone Inbox',remove)]]:
        frame=tk.Frame(root,bg='white')
        frame.pack(pady=5)
        for title,action in row:
            tk.Button(frame,text=title,command=action,padx=8).pack(side='left',padx=3)
    refresh()
    update()
    root.mainloop()

if __name__=='__main__':
    {'init':initialize,'start':start,'pair':panel}[sys.argv[1]]()
