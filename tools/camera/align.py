"""Local image matching. No external services, no change to original files."""
import argparse
import json
from pathlib import Path
import cv2 as cv
import numpy as np


def read(path):
    image=cv.imread(str(path))
    if image is None:
        raise ValueError(f"Unreadable image {path}")
    if max(image.shape[:2])>2400:
        factor=2400/max(image.shape[:2])
        image=cv.resize(image,None,fx=factor,fy=factor,interpolation=cv.INTER_AREA)
    return image


def fit(reference,moving):
    detector=cv.SIFT_create(nfeatures=6500)
    def extract(image):
        return detector.detectAndCompute(cv.cvtColor(image,cv.COLOR_BGR2GRAY),None)
    a,da=extract(moving)
    b,db=extract(reference)
    if da is None or db is None or len(db)<2:
        raise ValueError("Not enough texture. Use manual control points.")
    matches=[i for i,j in cv.BFMatcher().knnMatch(da,db,k=2) if i.distance<.72*j.distance]
    if len(matches)<14:
        raise ValueError("Too few reliable matches.")
    src=np.float32([a[m.queryIdx].pt for m in matches])
    dst=np.float32([b[m.trainIdx].pt for m in matches])
    M,mask=cv.estimateAffinePartial2D(src,dst,method=cv.RANSAC,ransacReprojThreshold=3)
    if M is None or mask.sum()<12 or mask.mean()<.4:
        raise ValueError("Inconsistent landmark geometry.")
    ok=mask.ravel().astype(bool)
    for pts,image in ((src,moving),(dst,reference)):
        if cv.contourArea(cv.convexHull(pts[ok]))<.025*np.prod(image.shape[:2]):
            raise ValueError("Matches are too clustered to support alignment.")
    errors=(src[ok]@M[:,:2].T+M[:,2])-dst[ok]
    rms=float(np.sqrt(np.mean(np.sum(errors**2,axis=1))))
    return M,dict(inliers=int(mask.sum()),matches=len(matches),rms_pixels=rms,matrix=M.tolist())


def main():
    parser=argparse.ArgumentParser()
    parser.add_argument("reference",type=Path)
    parser.add_argument("moving",type=Path,nargs="+")
    parser.add_argument("--out",type=Path,required=True)
    args=parser.parse_args()
    args.out.mkdir(parents=True,exist_ok=False)
    ref=read(args.reference)
    size=ref.shape[:2][::-1]
    result=[]
    for i,path in enumerate(args.moving):
        try:
            img=read(path)
            M,summary=fit(ref,img)
            layer=cv.warpAffine(cv.cvtColor(img,cv.COLOR_BGR2BGRA),M,size)
            preview=cv.addWeighted(ref,.5,layer[:,:,:3],.5,0)
            preview[layer[:,:,3]==0]=ref[layer[:,:,3]==0]
            for tag,data in (("aligned",layer),("check",preview)):
                if not cv.imwrite(str(args.out/f"{i:03d}-{tag}.png"),data):
                    raise IOError("Cannot write result")
            result.append(dict(source=path.name,**summary))
        except ValueError as exc:
            result.append(dict(source=path.name,rejected=str(exc)))
    (args.out/"alignment.json").write_text(json.dumps(result,indent=2))
    print(json.dumps(result,indent=2))
    if all("rejected" in r for r in result):
        raise SystemExit(1)


if __name__=="__main__":
    main()
