#!/system/bin/sh
# Fixed per-app mitigation after MagiskSU is ready. Never restores shared pages.
set -eu
[ "$(id -u)" = 0 ]
[ "$(getprop ro.product.model)" = OWW211 ]
[ "$(getprop ro.build.display.id)" = OWW211_11_A.142 ]

package_result=0
package_path=$(/system/bin/cmd package path com.salt.music 2>&1) || package_result=$?
if [ "$package_result" != 0 ] && [ "$package_result" != 1 ]; then
  echo "Package service lookup failed ($package_result): $package_path" >&2
  exit 1
fi
case "$package_path" in
  package:*) ;;
  '') printf 'SALT_COMPAT=not_installed\n'; exit 0 ;;
  *) echo 'Unexpected package lookup response' >&2; exit 1 ;;
esac

property=wrap.com.salt.music
wanted=LD_LIBRARY_PATH=/debug_ramdisk/cleanlibs
current=$(getprop "$property")
if [ -n "$current" ] && [ "$current" != "$wanted" ]; then
  printf 'SALT_COMPAT=preserved\n'
  exit 0
fi

clean=/debug_ramdisk/cleanlibs/liblog.so
[ -r "$clean" ]
[ "$(sha256sum "$clean" | cut -d ' ' -f 1)" = 5571428d6e2999b627bb25d4db9637a391598e366b535ac19e151193995168ec ]
if [ "$current" = "$wanted" ]; then
  printf 'SALT_COMPAT=already\n'
  exit 0
fi

setprop "$property" "$wanted"
[ "$(getprop "$property")" = "$wanted" ]
printf 'SALT_COMPAT=applied\n'
