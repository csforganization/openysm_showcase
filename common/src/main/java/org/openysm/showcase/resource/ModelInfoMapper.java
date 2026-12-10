package org.openysm.showcase.resource;

import it.unimi.dsi.fastutil.objects.Object2ObjectArrayMap;
import org.openysm.showcase.model.format.ServerModelInfo;
import org.openysm.showcase.resource.models.AuthorInfo;
import org.openysm.showcase.resource.models.MainModelInfo;
import org.openysm.showcase.resource.models.Metadata;
import org.openysm.showcase.resource.models.ModelProperties;
import org.openysm.showcase.resource.models.forms.AbstractConfig;
import org.openysm.showcase.resource.models.forms.CheckboxConfig;
import org.openysm.showcase.resource.models.forms.ExtraAnimationButtons;
import org.openysm.showcase.resource.models.forms.RadioConfig;
import org.openysm.showcase.resource.models.forms.RangeConfig;
import org.openysm.showcase.resource.pojo.RawYsmModel;
import org.openysm.showcase.util.data.OrderedStringMap;
import org.openysm.showcase.util.data.StringMapPair;
import org.openysm.showcase.util.data.StringPair;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Maps raw model metadata and properties without assembling client resources. */
public final class ModelInfoMapper {
    private static final OrderedStringMap<String, String> DEFAULT_EXTRA_ANIM;
    static {
        Object2ObjectArrayMap<String,String> object2ObjectArrayMap = new Object2ObjectArrayMap<>();
        for (int i = 0; i < 10; i++) {
            object2ObjectArrayMap.put("extra" + i, String.valueOf(i));
        }
        DEFAULT_EXTRA_ANIM = new OrderedStringMap<>(object2ObjectArrayMap);
    }

    private ModelInfoMapper() {}

    public static ServerModelInfo buildModelInfo(RawYsmModel raw) {
        int bones = 0;
        int cubes = 0;
        int faces = 0;
        if (raw.mainEntity.mainModel != null) {
            bones = raw.mainEntity.mainModel.bones.size();
            for (RawYsmModel.RawBone bone : raw.mainEntity.mainModel.bones) {
                cubes += bone.cubes.size();
                for (RawYsmModel.RawCube cube : bone.cubes) {
                    faces += cube.faces.size();
                }
            }
        }
        return buildModelInfo(raw, new MainModelInfo(bones, cubes, faces));
    }

    public static ServerModelInfo buildModelInfo(RawYsmModel raw, MainModelInfo stats) {
        RawYsmModel.RawMetadata rm = raw.metadata;
        List<AuthorInfo> authors = new ArrayList<>();
        for (RawYsmModel.RawMetadata.Author a : rm.authors) {
            authors.add(new AuthorInfo(a.name, a.role, new OrderedStringMap<>(new Object2ObjectArrayMap<>(a.contacts)), a.comment));
        }

        Metadata extraInfo = new Metadata(rm.name, rm.tips, new StringPair(rm.licenseType, rm.licenseDescription), authors.toArray(new AuthorInfo[0]), new OrderedStringMap<>(new Object2ObjectArrayMap<>(rm.links)));

        RawYsmModel.RawProperties rp = raw.properties;
        List<StringMapPair> classifyList = new ArrayList<>();
        for (RawYsmModel.ExtraAnimationClassify rCls : rp.extraAnimationClassifies) {
            classifyList.add(new StringMapPair(rCls.id, new OrderedStringMap<>(new Object2ObjectArrayMap<>(rCls.extras))));
        }

        List<ExtraAnimationButtons> buttonsList = new ArrayList<>();
        for (RawYsmModel.ExtraAnimationButton rBtn : rp.extraAnimationButtons) {
            List<AbstractConfig> metaList = new ArrayList<>();
            for (RawYsmModel.ConfigForm form : rBtn.forms) {
                if ("checkbox".equals(form.type)) {
                    metaList.add(new CheckboxConfig(form.title, form.description, form.defaultValue));
                } else if ("radio".equals(form.type)) {
                    metaList.add(new RadioConfig(form.title, form.description, form.defaultValue, new OrderedStringMap<>(new Object2ObjectArrayMap<>(form.labels))));
                } else if ("range".equals(form.type)) {
                    metaList.add(new RangeConfig(form.title, form.description, form.defaultValue, form.step, form.min, form.max));
                }
            }
            buttonsList.add(new ExtraAnimationButtons(rBtn.id, rBtn.name, rBtn.description, metaList.toArray(new AbstractConfig[0])));
        }
        ModelProperties properties = new ModelProperties(rp.heightScale,
                rp.widthScale,
                rp.defaultTexture,
                rp.previewAnimation,
                rp.extraAnimations.isEmpty() ? DEFAULT_EXTRA_ANIM : new OrderedStringMap<>(new Object2ObjectArrayMap<>(rp.extraAnimations)),
                buttonsList.toArray(new ExtraAnimationButtons[0]),
                classifyList.toArray(new StringMapPair[0]),
                rp.isFree,
                rp.renderLayersFirst,
                rp.disablePreviewRotation);

        RawYsmModel.RawFooter footer = raw.footer;
        Map<String, Map<String, String>> translations = new LinkedHashMap<>();
        for (Map.Entry<String, RawYsmModel.RawLanguageFile> entry : raw.languageFiles.entrySet()) {
            translations.put(entry.getKey(), entry.getValue().data);
        }
        return new ServerModelInfo(extraInfo,
                properties,
                stats,
                footer.version,
                rp.sha256 != null ? rp.sha256 : "",
                footer.extra, footer.time, footer.rand,
                translations);
    }
}
