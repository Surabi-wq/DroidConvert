# Third-party notices

## APKEditor split-manifest sanitation logic

The Play split metadata sanitation logic in AntiSplitReconstructionEngine is adapted from the merger implementation in [REAndroid/APKEditor](https://github.com/REAndroid/APKEditor), Copyright (C) 2022 REAndroid. The upstream project is licensed under the Apache License, Version 2.0. The full license text is in licenses/APACHE-2.0.txt.

## ARSCLib

DroidConvert uses io.github.reandroid:ARSCLib:1.4.0 by REAndroid for Android binary resource tables, binary manifests and APK module merging. ARSCLib is licensed under the Apache License, Version 2.0. Its license text is included in licenses/APACHE-2.0.txt.

No APKEditor or ARSCLib source files are bundled as a separate upstream binary; DroidConvert links the ARSCLib Maven artifact and adapts the cited sanitation algorithm.
