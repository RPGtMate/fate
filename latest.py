import hashlib,json,sys
v=sys.argv[1]; f=f'fate-table-{v}.apk'; d=open(f,'rb').read()
json.dump({'tag_name':'v'+v,'body':open(v+'.md').read().split('\n')[0],'assets':[{'name':f,'size':len(d),'digest':'sha256:'+hashlib.sha256(d).hexdigest(),'browser_download_url':f'https://raw.githubusercontent.com/RPGtMate/fate/apk/{f}'}]},open('latest.json','w'),indent=1)
