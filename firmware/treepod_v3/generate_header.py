with open('firmware/treepod_v3/dashboard.html', 'r', encoding='utf-8') as f:
    html = f.read()

with open('firmware/treepod_v3/dashboard_html.h', 'w', encoding='utf-8') as f:
    f.write('// Auto-generated header containing embedded HTML5 dashboard\n')
    f.write('#ifndef DASHBOARD_HTML_H\n#define DASHBOARD_HTML_H\n\n')
    f.write('static const char DASHBOARD_HTML[] PROGMEM = R"rawliteral(\n')
    f.write(html)
    f.write('\n)rawliteral";\n\n#endif // DASHBOARD_HTML_H\n')

print(f"dashboard_html.h successfully generated. Size: {len(html)} bytes")
