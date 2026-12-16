"""Private service domain for the disposable Android 17 test images."""


def service_domain(name):
    cil = ""
    for t, attrs in [
        (name, ["domain"]),
        (name + "_exec", ["file_type", "exec_type", "vendor_file_type"]),
        (name + "_data", ["file_type", "data_file_type"]),
    ]:
        cil += f"(type {t})\n(roletype object_r {t})\n"
        for attr in attrs:
            cil += f"(typeattributeset {attr} ({t}))\n"
    cil += f"""(allow init_202604 {name}_exec (file (read getattr map execute open)))
(allow init_202604 {name} (process (transition siginh rlimitinh)))
(allow {name} {name}_exec (file (read getattr map execute open entrypoint)))
(typetransition init_202604 {name}_exec process {name})
(allow {name} servicemanager_202604 (binder (call transfer)))
(allow servicemanager_202604 {name} (binder (call transfer)))
(allow {name} {name}_data (dir (search read write open getattr add_name remove_name)))
(allow {name} {name}_data (file (read write create getattr setattr lock append map unlink rename open ioctl)))
"""
    return cil
