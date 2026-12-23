# shellcheck shell=ksh
# The active, versioned mount gives us an unmodified reference even when
# Magic Mount has already projected our files onto the unversioned path.
active_apex() {
    version=$(awk '
        /moduleName="com[.]android[.]media[.]swcodec"/ && /isActive="true"/ {
            if (!match($0, /versionCode="[0-9]+"/)) exit 1
            print substr($0, RSTART + 13, RLENGTH - 14)
            found++
        }
        END { if (found != 1) exit 1 }
    ' /apex/apex-info-list.xml) || return 1
    case "$version" in ''|*[!0-9]*) return 1 ;; esac
    BASE_APEX=$VIEW@$version
    [ -d "$BASE_APEX" ] && [ "$VIEW" -ef "$BASE_APEX" ] &&
    [ -x "$BASE_APEX/bin/mediaswcodec" ] &&
    [ -f "$BASE_APEX/etc/media_codecs.xml" ]
}

mount_config() {
    mm=/data/adb/modules/magic_mount_rs
    [ -x "$mm/meta-mm" ] && [ ! -e "$mm/disable" ] && [ ! -e "$mm/remove" ] &&
    [ ! -e "$mm/update" ] &&
    awk '
        { sub(/#.*/, ""); gsub(/^[[:space:]]+|[[:space:]]+$/, "") }
        !length($0) { next }
        /^mountsource[[:space:]]*=[[:space:]]*"KSU"$/ { source++; next }
        /^umount[[:space:]]*=[[:space:]]*false$/ { umount++; next }
        /^partitions[[:space:]]*=[[:space:]]*\[[[:space:]]*"apex"[[:space:]]*\]$/ { apex++; next }
        /^extra_mount[[:space:]]*=[[:space:]]*\[[[:space:]]*\]$/ { extra++; next }
        { bad=1 }
        END { exit bad || source!=1 || umount!=1 || apex!=1 || extra!=1 }
    ' /data/adb/magic_mount/config.toml
}

codec_policy() {
    # Require the loader, Binder and worker operations and the W^X restrictions.
    # Leave the platform policy and its includes in place.
    policy=$BASE_APEX/etc/seccomp_policy/mediaswcodec.policy
    [ "$policy" -ef "$VIEW/etc/seccomp_policy/mediaswcodec.policy" ] &&
    awk '
        BEGIN {
            n=split("futex ioctl close dup ppoll fstat newfstatat munmap prctl clone exit lseek rt_sigprocmask openat write read pread64 exit_group rt_sigreturn", required)
        }
        { sub(/#.*/, ""); gsub(/[[:space:]]/, "") }
        /:/ { split($0, parts, ":"); if (parts[1] in rules) bad=1; rules[parts[1]]=parts[2] }
        END {
            for (i=1; i<=n; i++) if (rules[required[i]]!="1") bad=1
            wx="arg2in~PROT_EXEC||arg2in~PROT_WRITE"
            exit bad || rules["mmap"]!=wx || rules["mprotect"]!=wx
        }
    ' "$policy"
}
