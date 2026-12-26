#!/system/bin/sh
# Started as root by GpuModeStarter. Sets the lowest GPU clock to what is chosen in Settings, at every start and at every change. Settings may not write the
# clock itself: it leaves the choice in a property, and reads from q25_gpu_state what was really set. The state has the
# number of this start in it, so one from before a restart doesn't count.
PATH=$PATH:/data/adb/ksu/bin:/data/adb/magisk
FLOOR=/sys/kernel/ged/hal/custom_boost_gpu_freq
CLOCKS=/proc/gpufreqv2/gpu_working_opp_table
CHOICE=persist.sys.q25_gpu_mode

exec 9>/dev/q25_gpu_mode.lock
flock -n 9 9>&9 || exit 0  # already running. Android's shell closes 9 for commands that don't ask for it

until [ "$(getprop sys.boot_completed)" = 1 ]; do sleep 2; done
BOOT=$(settings get global boot_count)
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
