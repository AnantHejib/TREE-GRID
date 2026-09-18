with open('firmware/treepod_v3/dashboard.html', 'r', encoding='utf-8') as f:
    html = f.read()

header = '#pragma once\n#include <Arduino.h>\n\nconst char DASHBOARD_HTML[] PROGMEM = R"rawliteral(\n' + html + '\n)rawliteral";\n'

with open('firmware/treepod_v3/dashboard_html.h', 'w', encoding='utf-8') as f:
    f.write(header)

print('Generated dashboard_html.h successfully, bytes:', len(header))
