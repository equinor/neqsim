"""Index COM member names and BackDoor monikers without starting UniSim."""

import argparse
import json
import re
from pathlib import Path

# A datasheet may list a scalar, an indexed point, or a hierarchical path.
_MONIKER = re.compile(
    r"(?:(?:[A-Za-z_]\w*\.\d+(?:\.(?:\[\]|\d+))?(?:\([^()\r\n]*\))?)/?)*"
    r":[A-Za-z_]\w*\.\d+(?:\.(?:\[\]|\d+))*"
)


def type_members(library):
    """Enumerate the names, parameters and DISPIDs declared by an ITypeLib."""
    types = {}
    for i in range(library.GetTypeInfoCount()):
        info = library.GetTypeInfo(i)
        attr = info.GetTypeAttr()
        name = library.GetDocumentation(i)[0]
        members = []
        for j in range(attr.cFuncs):
            desc = info.GetFuncDesc(j)
            names = info.GetNames(desc.memid)
            members.append(
                {
                    "name": names[0],
                    "parameters": list(names[1:]),
                    "id": desc.memid,
                    "invoke_kind": desc.invkind,
                }
            )
        for j in range(attr.cVars):
            desc = info.GetVarDesc(j)
            members.append(
                {"name": info.GetDocumentation(desc.memid)[0], "id": desc.memid}
            )
        types[name] = members
    return types


def rdf_monikers(folder):
    """Read monikers embedded in ANSI, UTF-8 or UTF-16 datasheet definitions."""
    result = {}
    for path in sorted(Path(folder).rglob("*")):
        if path.is_file() and path.suffix.lower() == ".rdf":
            data = path.read_bytes()
            if data.startswith((b"\xff\xfe", b"\xfe\xff")):
                text = data.decode("utf-16")
            elif b"\x00" in data[:256]:
                text = data.decode(
                    "utf-16-be" if data.startswith(b"\0") else "utf-16-le",
                    errors="replace",
                )
            else:
                text = data.decode("latin-1")
            result[str(path.relative_to(folder))] = sorted(set(_MONIKER.findall(text)))
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("typelib", type=Path, help="installed unisimdesign.tlb")
    parser.add_argument(
        "support", type=Path, help="installed Support directory with .rdf files"
    )
    parser.add_argument("output", type=Path, help="local JSON index")
    args = parser.parse_args()
    import pythoncom

    if not args.support.is_dir():
        parser.error("Support directory does not exist")
    # Load from disk without opening a COM server or registering the library.
    library = pythoncom.LoadTypeLib(str(args.typelib.resolve(strict=True)))
    index = {"types": type_members(library), "datasheets": rdf_monikers(args.support)}
    args.output.write_text(
        json.dumps(index, sort_keys=True, indent=2), encoding="utf-8"
    )


if __name__ == "__main__":
    main()
