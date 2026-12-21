# Images

`banner.png` is artwork. The `screen-*.png` files are real captures from a phone running this build,
with the phone's own navigation bar trimmed off the bottom so the shots show the app rather than the
device.

If you replace them, keep the names — the README points at them directly:

    screen-home.png       screen-formats.png    screen-browser.png    screen-tools.png
    screen-files.png      screen-security.png   screen-status.png     screen-about.png

To take more:

    adb exec-out screencap -p > screen-whatever.png
