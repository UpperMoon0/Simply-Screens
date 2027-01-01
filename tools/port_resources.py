#!/usr/bin/env python3
"""Adapt owned recipes, loot and language resources to each native pack format."""
import argparse,json,shutil
from pathlib import Path
ROOT=Path(__file__).resolve().parents[1]
def legacy_variant_model(value):
    """1.12 Variant.Deserializer supplies the block/ model directory itself."""
    if isinstance(value,list):
        if not value:raise ValueError('Empty legacy blockstate model array')
        return [legacy_variant_model(item) for item in value]
    if not isinstance(value,dict):raise ValueError('Malformed legacy blockstate model')
    result=dict(value)
    if 'model' in result:
        model=result['model']
        if not isinstance(model,str):raise ValueError('Malformed legacy blockstate model name')
        namespace,separator,path=model.partition(':')
        if not separator:namespace,path='',namespace
        if path.startswith('block/'):path=path[len('block/'):]
        result['model']=(namespace+':' if separator else '')+path
    return result
def legacy_variant_keys(variants):
    """1.12 model lookup uses the exact sorted property string, not a selector."""
    result={}
    for key,value in variants.items():
        if '=' not in key:normalized=key
        else:
            parts=key.split(',');pairs=[part.split('=') for part in parts]
            if any(len(pair)!=2 or not all(pair) for pair in pairs) or len({pair[0] for pair in pairs})!=len(pairs):
                raise ValueError('Malformed legacy blockstate variant: '+key)
            normalized=','.join('='.join(pair) for pair in sorted(pairs))
        if normalized in result:raise ValueError('Colliding legacy blockstate variant: '+normalized)
        result[normalized]=legacy_variant_model(value)
    return result
def generate(version,loader,output):
    output.mkdir(parents=True,exist_ok=True)
    legacy=version=='1.12.2'
    # The legacy ports use the maintained 1.20.1 controller assets, while their
    # loader overlays still have priority for native recipe/loot formats.
    roots = [ROOT/'common/src/main/resources']
    roots.append(ROOT/'common-1.20.1/src/main/resources')
    roots.append(ROOT/f'{loader}-{version}/src/main/resources')
    for root in roots:
        for source in root.rglob('*'):
            if not source.is_file() or source.suffix=='.bbmodel':continue
            relative=source.relative_to(root);name=relative.as_posix()
            if root == ROOT/'common-1.20.1/src/main/resources' and relative.stem != 'screen_controller':
                continue
            if legacy:
                if name.startswith('data/') and '/recipe/' not in name and '/recipes/' not in name:continue
                name=name.replace('data/simply_screens/recipe/', 'assets/simply_screens/recipes/').replace('data/simply_screens/recipes/', 'assets/simply_screens/recipes/')
            else:
                name=name.replace('/recipe/', '/recipes/').replace('/loot_table/', '/loot_tables/').replace('/tags/block/', '/tags/blocks/')
            target=output/name;target.parent.mkdir(parents=True,exist_ok=True)
            if source.suffix!='.json':shutil.copyfile(source,target);continue
            data=json.loads(source.read_text(encoding="utf-8"))
            if legacy and '/blockstates/' in name and 'variants' in data:
                data['variants']=legacy_variant_keys(data['variants'])
            if version=='1.16.5' and '/patchouli_books/' in name:
                if name.endswith('/book.json'):
                    data['model']='simply_screens:item/guide_book'
                    data['creative_tab']='simply_screens.tab'
                data=json.loads(json.dumps(data).replace('amethyst shard','quartz'))
            if version=='1.16.5' and '/lang/' in name:
                data.setdefault('itemGroup.simply_screens.tab', data.get('itemGroup.simply_screens', 'Simply Screens'))
                data.setdefault('itemGroup.simply_screens:tab', data.get('itemGroup.simply_screens', 'Simply Screens'))
            if '/recipes/' in name:
                data.pop('category',None);data.pop('show_notification',None)
                if 'id' in data.get('result',{}):data['result']['item']=data['result'].pop('id')
                # Amethyst does not exist before 1.17. Quartz is the native optical substitute.
                for value in data.get('key',{}).values():
                    if isinstance(value,dict) and value.get('item')=='minecraft:amethyst_shard':value['item']='minecraft:quartz'
            if legacy and '/lang/' in name:
                target=target.with_suffix('.lang');target.write_text(''.join(str(k)+'='+str(v).replace('\n','\\n')+'\n' for k,v in data.items()));continue
            target.write_text(json.dumps(data,ensure_ascii=False,indent=2)+'\n')
    if not legacy:(output/'pack.mcmeta').write_text(json.dumps({'pack':{'pack_format':6,'description':'Simply Screens resources'}})+'\n')
if __name__=='__main__':
    p=argparse.ArgumentParser();p.add_argument('--version',choices=['1.12.2','1.16.5'],required=True);p.add_argument('--loader',choices=['fabric','forge'],required=True);p.add_argument('--output',type=Path,required=True)
    args=p.parse_args();generate(args.version,args.loader,args.output)
