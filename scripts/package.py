from pathlib import Path
import zipfile
root=Path(__file__).resolve().parents[1]
output=root.parent/'VirtualBank-project.zip'
with zipfile.ZipFile(output,'w',zipfile.ZIP_DEFLATED) as archive:
 for file in root.rglob('*'):
  rel=file.relative_to(root)
  if file.is_file() and not any(x in {'target','artifacts','.git','node_modules'} for x in rel.parts) and (not file.name.startswith('.env') or file.name=='.env.example'):
   archive.write(file,Path('virtualbank')/rel)
print(output)
