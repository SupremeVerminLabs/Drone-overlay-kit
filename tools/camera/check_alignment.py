import cv2 as cv
import numpy as np
from align import fit
rng=np.random.default_rng(42)
a=cv.GaussianBlur(rng.integers(0,255,(440,600,3),dtype=np.uint8),(5,5),1.2)
m=cv.getRotationMatrix2D((300,220),11,1.05)
m[:,2]+=[8,14]
b=cv.warpAffine(a,m,(600,440))
recovered,report=fit(a,b)
assert np.allclose(recovered,cv.invertAffineTransform(m),atol=.2)
assert report["rms_pixels"]<1
try:
    fit(a,np.zeros_like(a))
except ValueError:
    pass
else:
    raise AssertionError("blank image accepted")
print(report)
