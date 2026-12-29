#!/system/bin/sh
# GpuModeStarter runs this as root. It sets the lowest GPU clock to what is chosen in Settings, at every start and at
# every change. Settings may not write the clock itself: it leaves the choice in a property, and reads from q25_gpu_state
# what was really set. The state has the number of this start in it, so one from before a restart doesn't count.
PATH=$PATH:/data/adb/ksu/bin:/data/adb/magisk
FLOOR=/sys/kernel/ged/hal/custom_boost_gpu_freq
CLOCKS=/proc/gpufreqv2/gpu_working_opp_table
CHOICE=persist.sys.q25_gpu_mode
LOCK=/dev/q25_gpu_mode.lock  # who is running: its process and stamp

until [ "$(getprop sys.boot_completed)" = 1 ]; do sleep 2; done
BOOT=$(settings get global boot_count)
STAMP=$BOOT@$BUILD  # BUILD comes from GpuModeStarter

# -9, as a shell that waits for a command takes other signals only after it. The minus: with the commands it runs.
OLD='Started as root by'  # 1.5.2 and older, which left no stamp. In two parts, or this script would find itself.
for pid in $(pgrep -f "$OLD GpuModeStarter"); do kill -9 -- "-$pid"; done
exec 9>>$LOCK
# Android's shell closes 9 for commands that don't ask for it.
tries=0
until flock -n 9 9>&9; do
  read -r pid stamp < $LOCK
  [ "$stamp" = "$STAMP" ] && exit 0  # already running
  [ -n "$pid" ] && kill -9 -- "-$pid"  # from before an update of the app, or before a restart of Android without the kernel
  [ $((tries += 1)) -gt 25 ] && exit 1  # some seconds
  sleep 0.2
done
echo "$$ $STAMP" > $LOCK

# The kernel wants the number of a line in its table, such as "[19] freq: 767000, ...". The last line is the lowest clock.
LOWEST=$(sed -n '$s/^\[0*\([0-9][0-9]*\)\].*/\1/p' $CLOCKS)
FAST=$(sed -n 's/^\[0*\([0-9][0-9]*\)\] freq: 767000,.*/\1/p' $CLOCKS)

while :; do
  [ -n "$(getprop $CHOICE)" ] || setprop $CHOICE default  # so that there is something to wait on
  choice=$(getprop $CHOICE)
  mode=default; line=$LOWEST
  [ "$choice" = performance ] && [ -n "$FAST" ] && mode=performance && line=$FAST
  [ -n "$line" ] && echo "$line" > $FLOOR && [ "$(cat $FLOOR)" = "$line" ] || mode=failed
  settings put global q25_gpu_state "$mode@$BOOT"
  [ $mode = failed ] && exit 1  # opening the page or the tile starts it again
  resetprop -w $CHOICE "$choice" >/dev/null 9>&- || sleep 5  # sleeps until the choice is another one
done
