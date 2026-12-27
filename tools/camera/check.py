import numpy as np
import cv2
from calibrate import solve
board=np.zeros((54,3),np.float32)
board[:,:2]=np.mgrid[:9,:6].T.reshape(-1,2)*35
k=np.array([[2400.,0,2000],[0,2400.,1500],[0,0,1.]])
views=[cv2.projectPoints(board,np.array([.3*np.sin(i),.4*np.cos(i),.1*i]),np.array([float(i*15-180),-80.,600.+i*20]),k,np.zeros(5))[0] for i in range(14)]
a=solve("mini2",(4000,3000),[board]*14,views)
assert a["rms_px"]<.001 and abs(a["matrix"][0][0]-2400)<.02
print("Synthetic intrinsics recovered",a["matrix"][0][0])
