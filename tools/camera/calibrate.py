"""Pack 23. Optical calibration from checkerboards. Never change the original photos."""
import argparse
import json
from pathlib import Path
import cv2
import numpy as np

def solve(model, size, objects, corners):
    if len(objects) < 10:
        raise ValueError("Need at least ten usable frames of one size and optical mode.")
    rms, k, d, rotations, shifts = cv2.calibrateCamera(objects, corners, size, None, None)
    errors = []
    for board, observed, r, t in zip(objects, corners, rotations, shifts):
        expected, _ = cv2.projectPoints(board, r, t, k, d)
        errors.append(float(np.sqrt(np.mean(np.sum((expected-observed)**2, axis=-1)))))
    if not np.isfinite(rms) or not np.isfinite(k).all() or not np.isfinite(d).all():
        raise ValueError("Degenerate fit. Vary target angle and position.")
    return dict(model=model, size=size, matrix=k.tolist(), distortion=d.ravel().tolist(),
                rms_px=float(rms), frame_rms_px=errors, nominal_width_per_m=size[0]/k[0,0])

def main():
    parser=argparse.ArgumentParser()
    parser.add_argument("folder",type=Path)
    parser.add_argument("output",type=Path)
    parser.add_argument("--model",choices=["mini2","air2-12","air2-48"],required=True)
    parser.add_argument("--cols",type=int,default=9)
    parser.add_argument("--rows",type=int,default=6)
    parser.add_argument("--square-mm",type=float,required=True)
    parser.add_argument("--correct",action="store_true")
    args=parser.parse_args()
    if args.output.exists() or args.square_mm<=0 or min(args.rows,args.cols)<3:
        parser.error("Choose a new output folder and check board dimensions.")
    board=np.zeros((args.cols*args.rows,3),np.float32)
    board[:,:2]=np.mgrid[:args.cols,:args.rows].T.reshape(-1,2)*args.square_mm
    paths=[p for p in sorted(args.folder.iterdir()) if p.suffix.lower() in ('.jpg','.jpeg','.png')]
    size=None
    corners=[]
    names=[]
    for p in paths:
        gray=cv2.imread(str(p),cv2.IMREAD_GRAYSCALE)
        if gray is None:
            continue
        if size and size!=gray.shape[::-1]:
            raise ValueError("Mixed photo sizes. Separate by camera mode.")
        size=gray.shape[::-1]
        ratio=min(1,1800/max(size))
        small=cv2.resize(gray,None,fx=ratio,fy=ratio,interpolation=cv2.INTER_AREA)
        ok,c=cv2.findChessboardCorners(small,(args.cols,args.rows),cv2.CALIB_CB_ADAPTIVE_THRESH | cv2.CALIB_CB_NORMALIZE_IMAGE)
        if ok:
            sub=cv2.cornerSubPix(gray,c/ratio,(9,9),(-1,-1),(cv2.TERM_CRITERIA_EPS+cv2.TERM_CRITERIA_MAX_ITER,40,.001))
            corners.append(sub)
            names.append(p.name)
    profile=solve(args.model,size,[board]*len(corners),corners)
    profile["frames"]=names
    args.output.mkdir(parents=True)
    (args.output/"camera.json").write_text(json.dumps(profile,indent=2))
    print(len(names),"usable frames, RMS",round(profile["rms_px"],3),"px")
    if args.correct:
        for p in paths:
            img=cv2.imread(str(p))
            if img is None:
                continue
            result=cv2.undistort(img,np.array(profile["matrix"]),np.array(profile["distortion"]))
            if not cv2.imwrite(str(args.output/(p.name+".png")),result):
                raise IOError(p.name)
if __name__=="__main__":
    main()
