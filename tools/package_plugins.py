"""Package reviewed local HTML, JS and CSS. Does not write to the vault or publish material."""
from pathlib import Path
import argparse
import os
import struct
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec

def bundle(root,code,revision,key):
    assert code in ('zh','math','en','physics','chem','bio') and 0<revision<2**31
    body=struct.pack('>IIIH',0x53585859,1,revision,len(code))+code.encode('ascii')
    for name in ('index.html','app.js','app.css'):
        file=root/code/name
        if file.is_symlink() or not file.resolve().is_relative_to(root.resolve()):
            raise ValueError('Invalid asset')
        raw=file.read_bytes()
        if not raw or (name=='index.html' and b'<!--SUBJECT_DATA-->' not in raw):
            raise ValueError('Incomplete bundle')
        body+=struct.pack('>I',len(raw))+raw
    signature=key.sign(body,ec.ECDSA(hashes.SHA256()))
    if len(body)+len(signature)+2>6*1024*1024:raise ValueError('Bundle too large')
    key.public_key().verify(signature,body,ec.ECDSA(hashes.SHA256()))
    return struct.pack('>H',len(signature))+signature+body

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('code',choices=['zh','math','en','physics','chem','bio'])
    parser.add_argument('revision',type=int)
    args=parser.parse_args()
    root=Path(__file__).resolve().parents[1]
    key_path=Path(os.environ['LOCALAPPDATA'])/'SuixinYiXie/signing/plugin-v1.pem'
    key=serialization.load_pem_private_key(key_path.read_bytes(),password=None)
    data=bundle(root/'app/build/generated/subjectWebAssets/subject-web',args.code,args.revision,key)
    dest=root/'build'/'plugins'/str(args.revision)/(args.code+'.sxplug')
    dest.parent.mkdir(parents=True,exist_ok=True)
    with dest.open('xb') as f:f.write(data)
    print(args.code,args.revision,len(data))
if __name__=='__main__':main()
