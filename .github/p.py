import json,urllib.request,time
B="https://photon.komoot.io/"
L="&lat=53.7965&lon=-1.5478"; RV="reverse?lat=53.7965&lon=-1.5478&limit=8"
ST="&osm_tag=railway:station&osm_tag=railway:halt"
for u in ["api/?q=leeds%20train%20station&limit=5","api/?q=leeds%20station&limit=5","api/?q=train%20station&limit=5"+L,"api/?q=leeds&limit=8"+ST,"api/?q=kings%20cross&limit=6"+ST,
 "api/?q=york&limit=6&osm_tag=amenity:pub","api/?q=york&limit=6&osm_tag=amenity:pub&countrycode=GB","api/?q=boston&limit=6&countrycode=GB","api/?q=boston&limit=6",
 RV+"&radius=5&osm_tag=amenity:pub",RV+"&radius=30"+ST,RV+"&radius=5&osm_tag=shop",RV+"&radius=10&osm_tag=tourism:museum&osm_tag=tourism:attraction&osm_tag=historic",
 "api/?q=wetherspoons&limit=6"+L,"api/?q=tesco&limit=6"+L,"api/?q=tesco&limit=6"+L+"&zoom=12&location_bias_scale=0.1","api/?q=pub&limit=6"+L]:
    time.sleep(1.2); print("\n##",u)
    try:
        r=urllib.request.Request(B+u+"&lang=en",headers={"User-Agent":"WhereNext/1.0 (Android trip planner; github.com/wellsey001)"})
        for f in json.load(urllib.request.urlopen(r,timeout=20))["features"]:
            p=f["properties"]; print("  ",p.get("name"),"|",p.get("osm_key"),p.get("osm_value"),"|",p.get("street"),p.get("city"),p.get("county"),p.get("countrycode"),f["geometry"]["coordinates"])
    except Exception as e: print("  ERR",e, getattr(e,'read',lambda:b'')()[:300])
