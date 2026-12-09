LTW (Large Thin Wrapper), the "OpenLTW" renderer of CS Launcher Plus
Copyright (c) 2025 artDev, SerpentSpirale, CADIndie. For use under LGPL-3.0.

WHAT IS INCLUDED
  libltw.so (arm64-v8a), unmodified, shipped inside the "ltw" component pack.
  Taken from the CS Launcher Plus release APK (lib/arm64-v8a/libltw.so,
  SHA-256 b8301f2de133949fb03344d150de3fbf1a25aefdb834d875a0ff69a5d3989e53).
  It is byte-identical to the library built by the MojoLauncher/LTW CI
  (artifact "output-aar", commit 3f1f4df).

SOURCE CODE
  https://github.com/MojoLauncher/LTW

LICENSE
  GNU Lesser General Public License v3.0 (licenses/LGPL-3.0.txt), which
  supplements the GNU General Public License v3.0 (licenses/GPL-3.0.txt).
  libltw.so is a separate shared library loaded at run time; you may replace
  it with your own build: install a component pack with id "ltw" that provides
  lib/libltw.so (Settings, import a component pack).
