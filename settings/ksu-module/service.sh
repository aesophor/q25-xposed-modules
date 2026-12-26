#!/system/bin/sh
# Sets the GPU mode chosen in Settings again. 19 is 767 MHz in the kernel's table of GPU clocks.
until [ "$(getprop sys.boot_completed)" = 1 ]; do sleep 2; done
sleep 10
[ "$(settings get global q25_gpu_mode)" = performance ] && echo 19 > /sys/kernel/ged/hal/custom_boost_gpu_freq
