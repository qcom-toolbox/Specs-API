' Answers WMI questions for Specs API on Windows versions where native calls are not possible.
' Reads "namespace|query|property,property" lines; writes "@" before each row, then name=value lines, then "#".
On Error Resume Next
Dim line, parts, service, rows, row, prop, wanted

Function Escaped(text)
    Dim i, c, out
    For i = 1 To Len(text)
        c = AscW(Mid(text, i, 1))
        If c < 0 Then c = c + 65536
        If c < 32 Or c > 126 Or c = 92 Then
            out = out & "\u" & Right("0000" & Hex(c), 4)
        Else
            out = out & Mid(text, i, 1)
        End If
    Next
    Escaped = out
End Function

Function Flat(value)
    Dim i, items()
    If IsArray(value) Then
        ReDim items(UBound(value))
        For i = 0 To UBound(value)
            items(i) = CStr(value(i))
        Next
        Flat = Join(items, ",")
    Else
        Flat = Escaped(CStr(value))
    End If
End Function

Do While Not WScript.StdIn.AtEndOfStream
    line = WScript.StdIn.ReadLine
    parts = Split(line, "|")
    wanted = "," & LCase(parts(2)) & ","
    Set service = Nothing
    Set rows = Nothing
    Set service = GetObject("winmgmts:{impersonationLevel=impersonate}!\\.\" & parts(0))
    Set rows = service.ExecQuery(parts(1))
    For Each row In rows
        If Err.Number <> 0 Then
            Err.Clear
            Exit For
        End If
        WScript.StdOut.WriteLine "@"
        For Each prop In row.Properties_
            If InStr(wanted, "," & LCase(prop.Name) & ",") > 0 Then
                If Not IsNull(prop.Value) Then WScript.StdOut.WriteLine prop.Name & "=" & Flat(prop.Value)
            End If
        Next
    Next
    Err.Clear
    WScript.StdOut.WriteLine "#"
Loop
