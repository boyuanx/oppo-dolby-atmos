# Insert the module's entry into the signed APEX's own decoder list. Never
# replace stock codec definitions with those from the builder's APEX.
BEGIN {
    while ((rc = getline line < fragment) > 0) entry = entry line "\n"
    if (rc < 0 || !length(entry)) exit 1
}
{
    text = text $0 "\n"
}
END {
    # Ignore XML comments when counting tags. Preserve them in the output.
    sub(/\n+$/, "\n", text)
    check = text
    while (match(check, /<!--/)) {
        nextpart = substr(check, RSTART + 4)
        end = index(nextpart, "-->")
        if (!end) exit 1
        check = substr(check, 1, RSTART - 1) substr(nextpart, end + 3)
    }
    if (check ~ /<!|c2\.dolby\.eac3|OMX\.dolby\.|audio\/(eac3|ac3)/) exit 1
    if (gsub(/<MediaCodecs[[:space:]]*>/, "&", check) != 1 ||
        gsub(/<\/MediaCodecs[[:space:]]*>/, "&", check) != 1 ||
        gsub(/<Decoders[[:space:]]*>/, "&", check) != 1 ||
        gsub(/<\/Decoders[[:space:]]*>/, "&", check) != 1) exit 1
    split(check, parts, /<Decoders[[:space:]]*>/)
    split(parts[2], body, /<\/Decoders[[:space:]]*>/)
    count = split(body[1], tags, /</)
    for (i = 1; i <= count; i++) {
        sub(/>.*/, "", tags[i])
        if (tags[i] ~ /^MediaCodec[[:space:]]/ &&
            tags[i] ~ /[[:space:]]name[[:space:]]*=[[:space:]]*["']c2\.android\.aac\.decoder["']/ &&
            tags[i] ~ /[[:space:]]type[[:space:]]*=[[:space:]]*["']audio\/mp4a-latm["']/) aac++
    }
    if (aac != 1 || gsub(/<\/Decoders[[:space:]]*>/, "&", text) != 1) exit 1
    match(text, /<\/Decoders[[:space:]]*>/)
    printf "%s%s    %s", substr(text, 1, RSTART - 1), entry, substr(text, RSTART)
}
